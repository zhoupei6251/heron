package org.dromara.heron.video.workbench;

import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.heron.domain.*;
import org.dromara.heron.domain.bo.VideoDraftBo;
import org.dromara.heron.domain.bo.VideoGenerateBo;
import org.dromara.heron.domain.bo.VideoStoryBo;
import org.dromara.heron.domain.bo.ProductionSubmitBo;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.VideoStoryVo;
import org.dromara.heron.domain.vo.VideoWorkVo;
import org.dromara.heron.domain.vo.ProductionReceiptVo;
import org.dromara.heron.api.IProductionService;
import org.dromara.heron.video.evidence.dataset.DatasetFetchService;
import org.dromara.heron.video.evidence.dataset.DatasetStoryContract;
import org.dromara.heron.video.evidence.dataset.DatasetWindowContract;
import org.dromara.heron.video.pipeline.VideoProductionDomain;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
import org.dromara.heron.persistence.mapper.HeronNewsWorkMapper;
import org.dromara.heron.persistence.mapper.HeronVideoVersionMapper;
import org.dromara.heron.kernel.support.HeronAccessService;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.dromara.heron.video.workbench.VideoWorkSupport.JSON;
import static org.dromara.heron.video.workbench.VideoWorkSupport.conflict;
import static org.dromara.heron.video.workbench.VideoWorkSupport.invalid;
import static org.dromara.heron.video.workbench.VideoWorkSupport.text;

/** 稿件保存、提交生产与策划结论：自 {@link VideoWorkServiceImpl} 原样拆出，事务由门面注解开启。 */
final class VideoWorkProduction {
    private final HeronNewsWorkMapper workMapper;
    private final HeronNewsCandidateMapper candidateMapper;
    private final HeronVideoVersionMapper versionMapper;
    private final HeronAccessService access;
    private final IProductionService production;
    private final VideoProductionDomain domain;
    /** 校验编辑后的策划结论要用生产同一条口径的数据：这里只取数，不落产物。 */
    private final DatasetFetchService datasets;
    private final VideoWorkSupport support;

    VideoWorkProduction(HeronNewsWorkMapper workMapper, HeronNewsCandidateMapper candidateMapper,
                        HeronVideoVersionMapper versionMapper,
                        HeronAccessService access, IProductionService production, VideoProductionDomain domain,
                        DatasetFetchService datasets, VideoWorkSupport support) {
        this.workMapper = workMapper;
        this.candidateMapper = candidateMapper;
        this.versionMapper = versionMapper;
        this.access = access;
        this.production = production;
        this.domain = domain;
        this.datasets = datasets;
        this.support = support;
    }

    VideoWorkVo saveDraft(long workId, VideoDraftBo bo) {
        support.requireWork(workId, "edit");
        if (bo == null || bo.expectedRevision() == null || bo.expectedRevision() < 1 || bo.expectedRevision() == Long.MAX_VALUE) throw invalid("草稿 revision 不合法");
        text(bo.title(), 200, "标题");
        text(bo.draft(), 16000, "草稿");
        if (bo.templateKey() == null || !bo.templateKey().matches("[a-zA-Z0-9_-]{1,80}")
            || bo.voiceKey() == null || !bo.voiceKey().matches("[a-zA-Z0-9_-]{1,80}")) throw invalid("模板或声音标识不合法");
        support.lockLane();
        domain.lockObject(workId);
        HeronNewsWork updated = MapstructUtils.convert(bo, HeronNewsWork.class);
        int changed = workMapper.lambda().set(HeronNewsWork::getTitle, updated.getTitle().strip())
            .set(HeronNewsWork::getDraft, updated.getDraft().replace("\r\n", "\n").replace('\r', '\n'))
            .set(HeronNewsWork::getTemplateKey, updated.getTemplateKey()).set(HeronNewsWork::getVoiceKey, updated.getVoiceKey())
            .set(HeronNewsWork::getRevision, bo.expectedRevision() + 1).set(HeronNewsWork::getUpdateBy, access.requireActor())
            .set(HeronNewsWork::getUpdateTime, support.now()).eq(HeronNewsWork::getId, workId)
            .eq(HeronNewsWork::getRevision, bo.expectedRevision()).updateCount();
        if (changed != 1) throw conflict("revision_conflict", "草稿已被其他操作更新");
        return support.workView(workMapper.selectById(workId));
    }

    ProductionReceiptVo generate(long workId, VideoGenerateBo bo) {
        support.requireWork(workId, "generate");
        if (bo == null || bo.expectedRevision() == null || bo.requestKey() == null || !bo.requestKey().matches("[a-zA-Z0-9._:-]{1,64}")) throw invalid("生成请求不合法");
        HeronNewsWork work = workMapper.selectById(workId);
        HeronVideoVersion version = currentVersionOf(work);
        JsonNode snapshot = version == null ? JSON.createObjectNode() : JSON.readTree(version.getInputSnapshot());
        var source = ProductionBizType.fromKind(snapshot.path("kind").asString(""));
        HeronNewsCandidate candidate = work == null || work.getCandidateId() == null
            ? null : candidateMapper.selectById(work.getCandidateId());
        GenerationEntryGates.requireManualGenerate(snapshot, source, candidate);
        EditorialOverride override = GenerationEntryGates.frozenSelectionOverride(snapshot);
        return production.submit(new ProductionSubmitBo(source, workId, bo.requestKey(), bo.expectedRevision(), null, null, override));
    }

    /** 自动模式提交：跳过对象级权限校验，决策与选择随提交一起进快照。 */
    ProductionReceiptVo generateForAuto(long workId, String requestKey,
                                       EditorialDecision decision,
                                       EditorialSelection selection) {
        return generateForAuto(workId, requestKey, decision, selection, null);
    }

    /**
     * Topic 自动线提交：除编辑决策与线内选择外，再冻结 Topic 快照/决策/认领身份。
     *
     * @param topic Topic 身份；旧 Vibe 自动线传 null
     */
    ProductionReceiptVo generateForAuto(long workId, String requestKey,
                                       EditorialDecision decision,
                                       EditorialSelection selection,
                                       ProductionSubmitBo.TopicBinding topic) {
        HeronNewsWork work = workMapper.selectById(workId);
        if (work == null) throw new HeronAccessException();
        if (requestKey == null || !requestKey.matches("[a-zA-Z0-9._:-]{1,64}")) throw invalid("生成请求不合法");
        HeronNewsCandidate candidate = candidateFor(work, selection);
        GenerationEntryGates.requireAutoGenerate(selection, candidate);
        return production.submit(new ProductionSubmitBo(
            ProductionBizType.fromKind(VideoProductionDomain.kindOf(selection)), workId, requestKey,
            work.getRevision(), decision, selection, null, topic));
    }

    /**
     * 当前版本的策划结论：人要在页面上改的就是它。
     *
     * <p>取的是当前版本冻结快照里的 selection.story，不是另存的一份：策划结论随冻结输入落盘，
     * 页面看到的必须与写稿时读的是同一份，否则人改的与片子讲的不是一回事。
     */
    VideoStoryVo story(long workId) {
        HeronNewsWork work = support.requireWork(workId, "query");
        HeronVideoVersion version = currentVersionOf(work);
        if (version == null) {
            throw new HeronBusinessException(404, "news_story_not_found", "这条作品还没有可编辑的策划结论");
        }
        JsonNode snapshot = JSON.readTree(version.getInputSnapshot());
        JsonNode selection = snapshot.path("selection");
        JsonNode story = selection.path("story");
        if (!story.isObject()) {
            throw new HeronBusinessException(400, "news_story_not_found",
                "这条片子没有策划结论：只有数据看板线与趋势洞察线带策划结论");
        }
        VideoStoryVo vo = new VideoStoryVo();
        vo.setWorkId(work.getId());
        vo.setVersionId(version.getId());
        vo.setVersionNo(version.getVersionNo());
        vo.setLine(selection.path("line").asString(""));
        vo.setDataSourceKey(selection.path("dataSourceKey").asString(""));
        vo.setPoints(DatasetWindowContract.pointsOf(snapshot));
        vo.setStory(JSON.convertValue(story, Map.class));
        vo.setNarratives(sorted(DatasetStoryContract.NARRATIVES));
        Map<String, List<String>> tensionKinds = new LinkedHashMap<>();
        DatasetStoryContract.TENSION_KINDS.forEach((narrative, kinds) -> tensionKinds.put(narrative, sorted(kinds)));
        vo.setTensionKinds(tensionKinds);
        vo.setProtagonistKinds(sorted(DatasetStoryContract.PROTAGONIST_KINDS));
        vo.setClaimKinds(sorted(DatasetStoryContract.CLAIM_KINDS));
        return vo;
    }

    /** 枚举给页面当下拉框：排序一次，Set.of 的迭代顺序每次 JVM 启动都不一样。 */
    private static List<String> sorted(Set<String> values) {
        List<String> list = new ArrayList<>(values);
        list.sort(String::compareTo);
        return list;
    }

    /**
     * 按人工编辑后的策划结论重出片。
     *
     * <p>沿用上一版的选材与取数口径，只换 story 一个键：改故事是改「这条片子讲什么事」，
     * 不是改「拿哪份数据」。编辑不产片等于没编辑，所以这个接口直接出片。
     */
    ProductionReceiptVo reproduceWithStory(long workId, VideoStoryBo bo) {
        return reproduce(support.requireWork(workId, "generate"), bo, access.requireActor());
    }

    /**
     * 自动纠错路径：后台线程没有会话，跳过对象级权限，编辑者记自动演员。
     *
     * <p>与人工路径走同一套校验——自动改故事不是绕过契约闸的口子。
     */
    ProductionReceiptVo reproduceWithStoryForAuto(long workId, VideoStoryBo bo, long actor) {
        HeronNewsWork work = workMapper.selectById(workId);
        if (work == null) throw new HeronAccessException();
        return reproduce(work, bo, actor);
    }

    private ProductionReceiptVo reproduce(HeronNewsWork work, VideoStoryBo bo, long actor) {
        if (bo == null || bo.expectedRevision() == null || bo.expectedRevision() < 1) throw invalid("策划结论的 revision 不合法");
        if (bo.requestKey() == null || !bo.requestKey().matches("[a-zA-Z0-9._:-]{1,64}")) throw invalid("生成请求不合法");
        if (bo.story() == null || bo.story().isEmpty()) throw invalid("策划结论为空");
        HeronVideoVersion version = currentVersionOf(work);
        if (version == null) {
            throw new HeronBusinessException(404, "news_story_not_found", "这条作品还没有可编辑的策划结论");
        }
        JsonNode snapshot = JSON.readTree(version.getInputSnapshot());
        JsonNode selection = snapshot.path("selection");
        if (!selection.isObject() || !selection.path("story").isObject()) {
            throw new HeronBusinessException(400, "news_story_not_found",
                "这条片子没有策划结论：只有数据看板线与趋势洞察线带策划结论");
        }
        EditorialStory original = EditorialStory.fromJson(selection.path("story"));
        EditorialStory edited = EditorialStory.fromJson(JSON.valueToTree(bo.story()));
        if (edited == null) throw invalid("策划结论不是对象");
        if (!EditorialStory.SCHEMA_VERSION.equals(edited.schemaVersion())) {
            throw new HeronBusinessException(400, "news_story_invalid",
                "策划结论的版本不是 " + EditorialStory.SCHEMA_VERSION);
        }
        // 策划依据是机器按数据算出来的，人不改：沿用上一版的。
        edited = edited.withBasis(original.basis());
        // 校验必须用生产同一条口径的数据：口径不同，这里过了生产那边照样解析不到引用。
        String sourceKey = selection.path("dataSourceKey").asString("");
        JsonNode dataset;
        try {
            dataset = datasets.snapshot(sourceKey, DatasetWindowContract.pointsOf(snapshot));
        } catch (RuntimeException e) {
            throw new HeronBusinessException(503, "news_story_dataset_unavailable",
                "取数失败，没法校验策划结论：" + e.getMessage());
        }
        List<String> problems = new ArrayList<>(DatasetStoryContract.violations(edited, dataset));
        problems.addAll(DatasetStoryContract.evidenceViolations(edited, dataset));
        if (!problems.isEmpty()) {
            throw new HeronBusinessException(409, "news_story_invalid", "策划结论不成立：" + String.join("；", problems));
        }
        Map<String, Object> newSelection = new LinkedHashMap<>(JSON.convertValue(selection, Map.class));
        newSelection.put("story", edited.toMap());
        Map<String, Object> newEditorial = new LinkedHashMap<>(JSON.convertValue(snapshot.path("editorial"), Map.class));
        // 改过的策划结论要能查出是谁改的。
        newEditorial.put("storyEditedBy", actor);
        newEditorial.put("storyEditedAt", support.now().toString());
        return production.submit(new ProductionSubmitBo(
            ProductionBizType.fromKind(snapshot.path("kind").asString(VideoProductionDomain.kindOfLine(newSelection))), work.getId(),
            bo.requestKey(), bo.expectedRevision(), null, null,
            new EditorialOverride(newSelection, newEditorial)));
    }

    /** 当前版本的冻结快照版本；没有当前版本就是还没出片。 */
    HeronVideoVersion currentVersionOf(HeronNewsWork work) {
        Long versionId = work == null ? null : work.getCurrentVersionId();
        return versionId == null ? null : versionMapper.selectById(versionId);
    }

    private HeronNewsCandidate candidateFor(HeronNewsWork work, EditorialSelection selection) {
        Long id = selection != null && selection.candidateId() != null ? selection.candidateId() : work.getCandidateId();
        return id == null ? null : candidateMapper.selectById(id);
    }
}
