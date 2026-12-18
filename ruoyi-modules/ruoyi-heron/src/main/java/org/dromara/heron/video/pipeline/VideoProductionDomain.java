package org.dromara.heron.video.pipeline;

import org.dromara.heron.api.contract.VisualMode;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import cn.hutool.core.util.IdUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.config.properties.HeronVibeProperties;
import org.dromara.heron.domain.*;
import org.dromara.heron.domain.bo.ProductionSubmitBo;
import org.dromara.heron.domain.vo.*;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.persistence.mapper.*;
import org.dromara.heron.api.IProductionDomain;
import org.dromara.heron.api.IProductionObjectScope;
import org.dromara.heron.api.IProductionDomainView;
import org.dromara.heron.video.evidence.dataset.DatasetScriptContract;
import org.dromara.heron.intake.profile.AccountProfileService;
import org.dromara.heron.api.contract.NewsScriptContract;
import org.dromara.heron.distribution.publish.PublishInventoryService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.*;

import static org.dromara.heron.video.pipeline.VideoProductionChecks.boundedJson;
import static org.dromara.heron.video.pipeline.VideoProductionChecks.conflict;

/** 新闻固定业务接缝。只依赖持久层、文件校验和能力，不反向注入生产提交服务。 */
@Slf4j
@Service("videoProductionDomain")
@RequiredArgsConstructor(onConstructor_ = @Autowired)
public class VideoProductionDomain implements IProductionDomain, IProductionObjectScope, IProductionDomainView {
    private final HeronNewsCandidateMapper candidateMapper;
    private final FrozenContextService contexts;
    private final HeronNewsWorkMapper workMapper;
    private final HeronVideoVersionMapper versionMapper;
    private final HeronDatasetUsageMapper datasetUsageMapper;
    private final PublishInventoryService inventory;
    private final ProductionCapabilityService capabilities;
    private final ProductionArtifactService artifacts;
    private final HeronProductionProperties properties;
    private final ObjectProvider<Clock> clocks;
    private final HeronVibeProperties vibeProperties;

    /** 兼容旧测试构造：没有 Vibe 配置时按默认 AI_VISION 冻结。 */
    public VideoProductionDomain(HeronNewsCandidateMapper candidateMapper, FrozenContextService contexts,
                                 HeronNewsWorkMapper workMapper, HeronVideoVersionMapper versionMapper,
                                 HeronDatasetUsageMapper datasetUsageMapper, PublishInventoryService inventory,
                                 ProductionCapabilityService capabilities, ProductionArtifactService artifacts,
                                 HeronProductionProperties properties, ObjectProvider<Clock> clocks) {
        this(candidateMapper, contexts, workMapper, versionMapper, datasetUsageMapper, inventory, capabilities,
            artifacts, properties, clocks, new HeronVibeProperties());
    }
    /** 跨图文/Vibe 的账号画像服务；可选注入，旧链路无画像时制作单不写画像引用。 */
    @Autowired(required = false)
    private AccountProfileService accountProfiles;
    /** Topic 决策账号读取；可选注入，非 Topic 入口不使用。 */
    @Autowired(required = false)
    private HeronTopicDecisionMapper topicDecisionMapper;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockObject(long bizId) {
        HeronNewsWork reference = workMapper.selectById(bizId);
        if (reference == null || candidateMapper.lockById(reference.getCandidateId()) == null
            || workMapper.lockById(bizId) == null) throw new HeronAccessException();
    }

    @Override
    public long ownerOf(long bizId) {
        HeronNewsWork work = workMapper.selectById(bizId);
        if (work == null) throw new HeronAccessException();
        return work.getOwnerId();
    }

    /**
     * 这条视频属于哪条子线：数据看板线、趋势线、知识解释线，还是文稿解说线。
     *
     * <p>由线内编辑的选择直接给出，不由模板名前缀反推——反推等于让命名决定业务。
     * 表现归因也按这一层分桶，所以取值和写入放在一处，免得两处各写一份判定。
     */
    public static String kindOf(EditorialSelection selection) {
        return VideoProductionSnapshot.kindOf(selection);
    }

    /**
     * 人工编辑路径只有节点没有对象：线名在节点里，照同样的口径推生产线。
     *
     * <p>推不出来就按解说线走：解说线是唯一不依赖数据源的线，猜错也比按数据线取空数据强。
     */
    public static String kindOfLine(Map<String, Object> node) {
        return VideoProductionSnapshot.kindOfLine(node);
    }

    /**
     * 创意引擎冻结路径的最小制作单：优先作品标题与策划角度，证据条目来自选题与候选。
     *
     * <p>完整制片 Agent 接入后可替换本方法，历史快照无 {@code productionBrief} 仍可读。
     */
    static ProductionBrief productionBriefFrozen(HeronNewsWork work, EditorialSelection selection,
                                               ProductionBizType source, String kind,
                                               AccountProfileRef accountProfile) {
        return VideoProductionSnapshot.productionBriefFrozen(work, selection, source, kind, accountProfile);
    }

    /** 纯手工证据单独标记，混合来源仍按新闻引用处理。 */
    static String sourceTypeOf(ProductionBizType source, JsonNode evidence) {
        return VideoProductionSnapshot.sourceTypeOf(source, evidence);
    }

    /** 总编辑判断：线、意图、理由，以及提示词版本，便于回溯「当时为什么这么选」。 */
    public static Map<String, Object> editorialNode(HeronNewsWork work, ProductionSubmitBo command) {
        return VideoProductionSnapshot.editorialNode(work, command);
    }

    /** 线内编辑结果：具体选了哪条候选、哪个数据集、哪套模板、引用了哪些证据。 */
    public static Map<String, Object> selectionNode(EditorialSelection selection) {
        return VideoProductionSnapshot.selectionNode(selection);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ProductionReservationVo reserve(ProductionSubmitBo command, long actorId, long taskId) {
        HeronNewsWork work = workMapper.selectById(command.bizId());
        if (work == null) throw new HeronAccessException();
        HeronNewsCandidate candidate = candidateMapper.selectById(work.getCandidateId());
        if (command.bizType() == ProductionBizType.music_video || candidate == null) throw new HeronAccessException();
        if (!Objects.equals(work.getRevision(), command.expectedRevision())) throw conflict("revision_conflict", "草稿版本已变化");
        if (work.getActiveTaskId() != null || candidate.getActiveTaskId() != null) throw conflict("inflight", "该候选已有在途任务");
        if (candidate.getPublishedAt() != null) throw conflict("published", "该候选已实际发布，不可重复生产");
        ProductionBizType source = command.bizType();
        ProductionBizType lane = source.admissionLane(properties.isCreativeEngineEnabled());
        if (!capabilities.capability(lane).available()) {
            throw new HeronBusinessException(503, "news_capability_unavailable", "执行能力未就绪：" + lane);
        }
        if (work.getNextVersion() == Integer.MAX_VALUE) throw conflict("version_limit", "版本序号已达上限");
        long versionId = IdUtil.getSnowflakeNextId();
        // 冻结：内容与 hash 先落独立上下文行，版本与任务再引用同一份字节。
        // 三个地方（context / version / task）字节相同，谁被改都能立刻发现。
        String input = new VideoProductionSnapshot(properties, vibeProperties, accountProfiles, topicDecisionMapper)
            .build(command, work, candidate, source, lane);
        boundedJson(input);
        contexts.freeze(work.getId(), versionId, taskId, work.getNextVersion(), actorId, input);
        HeronVideoVersion version = new HeronVideoVersion();
        version.setId(versionId);
        version.setWorkId(work.getId());
        version.setOwnerId(work.getOwnerId());
        version.setVersionNo(work.getNextVersion());
        version.setTaskId(taskId);
        version.setInputSnapshot(input);
        version.setReviewStatus("pending");
        version.setCreateBy(actorId);
        version.setUpdateBy(actorId);
        version.setCreateTime(now());
        version.setUpdateTime(now());
        if (versionMapper.insert(version) != 1) throw conflict("reserve_failed", "版本预留失败");
        int changed = workMapper.lambda().set(HeronNewsWork::getNextVersion, work.getNextVersion() + 1)
            .set(HeronNewsWork::getActiveTaskId, taskId).set(HeronNewsWork::getUpdateBy, actorId)
            .set(HeronNewsWork::getUpdateTime, now()).eq(HeronNewsWork::getId, work.getId())
            .eq(HeronNewsWork::getRevision, command.expectedRevision()).isNull(HeronNewsWork::getActiveTaskId).updateCount();
        int claimed = candidateMapper.lambda().set(HeronNewsCandidate::getActiveTaskId, taskId)
            .set(HeronNewsCandidate::getUpdateBy, actorId).set(HeronNewsCandidate::getUpdateTime, now())
            .eq(HeronNewsCandidate::getId, candidate.getId()).isNull(HeronNewsCandidate::getActiveTaskId)
            .isNull(HeronNewsCandidate::getPublishedAt).updateCount();
        if (changed != 1 || claimed != 1) throw conflict("reserve_conflict", "候选或草稿状态已变化");
        log.info("生产版本已预留 taskId={} versionId={} workId={} versionNo={} lane={}",
            taskId, versionId, work.getId(), work.getNextVersion(), lane);
        return new ProductionReservationVo(versionId, work.getOwnerId(), input);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void complete(HeronProductionTask task, ProductionResultVo result) {
        HeronVideoVersion version = versionMapper.lockById(task.getVersionId());
        requireTask(version, task);
        if (!"running".equals(task.getStatus()) || !JsonUtils.getJsonMapper().readTree(version.getInputSnapshot())
            .equals(JsonUtils.getJsonMapper().readTree(task.getInputSnapshot()))) throw conflict("completion_conflict", "任务状态或冻结输入不匹配");
        HeronNewsWork work = workMapper.selectById(task.getBizId());
        HeronNewsCandidate candidate = candidateMapper.selectById(work.getCandidateId());
        if (!Objects.equals(work.getActiveTaskId(), task.getId())
            || !Objects.equals(candidate.getActiveTaskId(), task.getId()) || candidate.getPublishedAt() != null
            || version.getArtifactManifest() != null || version.getCleanupStartedAt() != null) {
            throw conflict("completion_conflict", "该版本已完成或不属于当前任务");
        }
        if (result == null) throw conflict("manifest_invalid", "生成结果缺失");
        boundedJson(result.resultJson());
        JsonNode content = JsonUtils.getJsonMapper().readTree(result.resultJson());
        if (!content.isObject() || !content.path("script").isObject() || !content.path("durationMs").isIntegralNumber()
            || content.path("durationMs").asLong() <= 0) throw conflict("result_invalid", "脚本或实测时长缺失");
        boolean trend = trend(version);
        boolean dataBoard = dataBoard(version);
        boolean dataBoardLine = dataBoard || trend;
        if (dataBoardLine && !content.path("dataset").isObject()) {
            throw conflict("result_invalid", trend ? "趋势线缺少快照" : "数据看板缺少快照");
        }
        List<String> violations = dataBoardLine
            ? DatasetScriptContract.violations(content.path("script"), content.path("dataset"))
            : NewsScriptContract.violations(content.path("script"));
        if (!violations.isEmpty()) throw conflict("script_contract", "稿件退回写稿：" + String.join("；", violations));
        String checks = JsonUtils.toJsonString(content.path("checks"));
        validateChecks(checks, requiredGates(version));
        if (creativeVersion(version) && !content.path("subtitlesBurned").asBoolean(false)) {
            throw conflict("creative_subtitles_missing", "无旁白创意视频必须烧录分镜字幕");
        }
        // 审稿记录必须随结果一起落库；缺失即视为没审过，自动发布会被门禁挡住
        JsonNode reviewRecord = content.path("editorialReview");
        if (!reviewRecord.isObject()) throw conflict("result_invalid", "缺少 AI 审稿记录");
        String editorialReview = JsonUtils.toJsonString(reviewRecord);
        // 质量报告与内容属性是辅助层：缺失只说明没做过，不阻塞版本完成，更不参与发布门禁。
        JsonNode qualityRecord = content.path("qualityReport");
        String qualityReport = qualityRecord.isObject() ? JsonUtils.toJsonString(qualityRecord) : null;
        if (qualityReport != null) boundedJson(qualityReport);
        JsonNode profileRecord = content.path("contentProfile");
        String contentProfile = profileRecord.isObject() ? JsonUtils.toJsonString(profileRecord) : null;
        if (contentProfile != null) boundedJson(contentProfile);
        validateManifest(version, task, result.artifacts(), true);
        JsonNode creative = creativeVersion(version) ? creativeDelivery(result.artifacts()) : null;
        ProductionArtifactVo cover = result.artifacts().stream().filter(file -> "cover".equals(file.kind()))
            .findFirst().orElse(null);
        String coverUrl = content.path("coverUrl").asString(null);
        if ((cover == null) != (coverUrl == null)
            || (cover != null && !VideoProductionPipeline.coverUrl(task.getBizId(), task.getVersionId(), cover.artifactId())
                .equals(coverUrl))) {
            throw conflict("cover_invalid", "封面地址必须指向本版本清单里的原比例封面");
        }
        boolean coverGate = false;
        boolean burnGate = false;
        for (JsonNode check : content.path("checks")) {
            coverGate |= "cover".equals(check.path("gate").asString(""));
            burnGate |= "subtitles_burn".equals(check.path("gate").asString(""));
        }
        if ((cover != null && !coverGate) || (content.path("subtitlesBurned").asBoolean(false) && !burnGate)) {
            throw conflict("checks_incomplete", "封面或字幕烧录已启用但缺少对应交付闸");
        }
        String manifest = JsonUtils.toJsonString(result.artifacts());
        boundedJson(manifest);
        verifyReports(result.artifacts(), JsonUtils.toJsonString(content.path("script")), checks);
        int changed = versionMapper.lambda().set(HeronVideoVersion::getScript, JsonUtils.toJsonString(content.path("script")))
            .set(HeronVideoVersion::getArtifactManifest, manifest)
            .set(coverUrl != null, HeronVideoVersion::getCoverUrl, coverUrl).set(HeronVideoVersion::getChecks, checks)
            .set(HeronVideoVersion::getEditorialReview, editorialReview)
            .set(HeronVideoVersion::getDurationMs, content.path("durationMs").asLong())
            .set(qualityReport != null, HeronVideoVersion::getQualityReport, qualityReport)
            .set(contentProfile != null, HeronVideoVersion::getContentProfile, contentProfile)
            .set(HeronVideoVersion::getUpdateBy, task.getActorId()).set(HeronVideoVersion::getUpdateTime, now())
            .eq(HeronVideoVersion::getId, version.getId()).eq(HeronVideoVersion::getTaskId, task.getId())
            .isNull(HeronVideoVersion::getArtifactManifest).isNull(HeronVideoVersion::getScript)
            .isNull(HeronVideoVersion::getChecks).isNull(HeronVideoVersion::getCleanupStartedAt).updateCount();
        if (changed != 1) throw conflict("completion_conflict", "版本结果只能写入一次");
        if (workMapper.lambda().set(HeronNewsWork::getCurrentVersionId, version.getId())
            .set(HeronNewsWork::getUpdateBy, task.getActorId()).set(HeronNewsWork::getUpdateTime, now())
            .eq(HeronNewsWork::getId, task.getBizId()).eq(HeronNewsWork::getActiveTaskId, task.getId()).updateCount() != 1) {
            throw conflict("completion_conflict", "作品在途指针已变化");
        }
        if (dataBoardLine) {
            recordDatasetUsage(task, content.path("dataset"));
        }
        // 已完成可试听，并不代表配乐、音效、编辑审片等已具备准入条件。
        if (creative == null || creative.path("mediaPublishEligible").asBoolean(false)
            && org.dromara.heron.kernel.support.PublishGateChecks.visualAccepted(qualityRecord)) {
            version.setDurationMs(content.path("durationMs").asLong());
            var scheduling = ProductionBizType.valueOf(task.getBizType());
            var contentLine = scheduling == ProductionBizType.vibe_video
                ? ProductionBizType.fromKind(JsonUtils.getJsonMapper().readTree(version.getInputSnapshot()).path("kind").asString(""))
                : scheduling;
            inventory.admit(version, task.getBizId(), work.getCandidateId(), contentLine, editorialReview, qualityReport);
        }
        log.info("生产版本已交付 taskId={} versionId={} durationMs={} artifacts={} dataBoardLine={}",
            task.getId(), version.getId(), content.path("durationMs").asLong(),
            result.artifacts() == null ? 0 : result.artifacts().size(), dataBoardLine);
    }

    /** 完成才记账：失败或重跑不占用 7 天去重窗口。 */
    private void recordDatasetUsage(HeronProductionTask task, JsonNode dataset) {
        HeronDatasetUsage usage = new HeronDatasetUsage();
        usage.setId(IdUtil.getSnowflakeNextId());
        usage.setSourceKey(dataset.path("source_key").asString(""));
        usage.setEntity(entityOf(dataset));
        usage.setMetric(dataset.path("metric").path("key").asString(""));
        usage.setVersionId(task.getVersionId());
        usage.setUsedAt(now());
        usage.setCreateBy(task.getActorId());
        usage.setUpdateBy(task.getActorId());
        usage.setCreateTime(now());
        usage.setUpdateTime(now());
        if (datasetUsageMapper.insert(usage) != 1) {
            throw conflict("usage_record_failed", "数据看板使用账本写入失败");
        }
    }

    /** 当前按 source_key 去重，entity 先落指标；等单源多实体上线再收紧到 entity。 */
    static String entityOf(JsonNode dataset) {
        String metric = dataset.path("metric").path("key").asString("");
        return metric.isBlank() ? dataset.path("source_key").asString("") : metric;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(HeronProductionTask task) {
        HeronNewsWork work = workMapper.selectById(task.getBizId());
        if (work == null) throw new HeronAccessException();
        candidateMapper.lambda().set(HeronNewsCandidate::getActiveTaskId, null)
            .set(HeronNewsCandidate::getUpdateBy, task.getActorId()).set(HeronNewsCandidate::getUpdateTime, now())
            .eq(HeronNewsCandidate::getId, work.getCandidateId()).eq(HeronNewsCandidate::getActiveTaskId, task.getId()).update();
        workMapper.lambda().set(HeronNewsWork::getActiveTaskId, null)
            .set(HeronNewsWork::getUpdateBy, task.getActorId()).set(HeronNewsWork::getUpdateTime, now())
            .eq(HeronNewsWork::getId, task.getBizId()).eq(HeronNewsWork::getActiveTaskId, task.getId()).update();
    }

    private VideoProductionChecks deliveryChecks() {
        return new VideoProductionChecks(artifacts, properties);
    }

    /** 版本冻结输入里的 kind 决定产物清单、闸清单与脚本契约；不读实时配置，重放口径一致。 */
    public boolean dataBoard(HeronVideoVersion version) {
        return VideoProductionChecks.dataBoard(version);
    }

    /** 趋势洞察线：和数据看板共用取数，但多一道趋势判定闸与一份 trend.json 产物。 */
    public boolean trend(HeronVideoVersion version) {
        return VideoProductionChecks.trend(version);
    }

    /** 知识解释线：素材来自固定版本的知识包，产物多一份 citations.json、闸多一道引用校验。 */
    public boolean knowledgeExplainer(HeronVideoVersion version) {
        return VideoProductionChecks.knowledgeExplainer(version);
    }

    public static boolean creativeVersion(HeronVideoVersion version) {
        return VideoProductionChecks.creativeVersion(version);
    }

    /** 版本冻结输入是否要求人工审片（不调用视觉模型，成片停在待审）。 */
    public static boolean humanReview(HeronVideoVersion version) {
        return VideoProductionChecks.humanReview(version);
    }

    /** 创作模式附加独立 QA 闸，不去掉原线的事实与授权闸。 */
    public Set<String> requiredGates(HeronVideoVersion version) {
        return VideoProductionChecks.requiredGates(version);
    }

    /** 查询、审核、下载均核对版本与任务的不可变归属。 */
    public void requireTask(HeronVideoVersion version, HeronProductionTask task) {
        VideoProductionChecks.requireTask(version, task);
    }

    /** 只接受完整、同版本同尝试的清单；过期查询可只校验描述而不读取文件。 */
    public void validateManifest(HeronVideoVersion version, HeronProductionTask task, List<ProductionArtifactVo> files, boolean verifyFiles) {
        deliveryChecks().validateManifest(version, task, files, verifyFiles);
    }

    /** 只信任当前交付清单中与本成片字节绑定的创意审片件。 */
    public JsonNode creativeDelivery(List<ProductionArtifactVo> files) {
        return deliveryChecks().creativeDelivery(files);
    }

    /** DB 审片内容与已校验报告文件必须一致，不能对另一个脚本/闸报告作决议。 */
    public void verifyReports(List<ProductionArtifactVo> files, String script, String checks) {
        deliveryChecks().verifyReports(files, script, checks);
    }

    /** 闸口必须全部存在且通过，检查明细按各闸的实测字段验收。 */
    public void validateChecks(String checks, boolean dataBoard) {
        VideoProductionChecks.validateChecks(checks, dataBoard);
    }

    /** 按版本自己的产线取闸集：趋势线有 trend 闸，文章线没有 data 闸。 */
    public void validateChecks(String checks, HeronVideoVersion version) {
        VideoProductionChecks.validateChecks(checks, version);
    }

    /**
     * 校验完整闸报告：必需闸必须全部出现且通过，明细字段与实测值只接受安全形状。
     *
     * <p>sfx 的显式 SKIP 是唯一放行的未通过项，必须带状态、错误码与 skipped/missingAsset 指标，
     * 且不能声称 rendered。音轨、封面与冻结段的诊断信息仅在对应闸内按字段接受。
     *
     * @param checks        闸报告 JSON 数组
     * @param requiredGates 本产线要求的闸名集合
     * @throws HeronBusinessException 409 {@code news_checks_invalid}/{@code news_gate_failed}/{@code news_checks_incomplete}
     */
    public void validateChecks(String checks, Set<String> requiredGates) {
        VideoProductionChecks.validateChecks(checks, requiredGates);
    }

    /** 新闻文件使用固定服务端布局，逐层拒绝符号链接；复用底座哈希校验。 */
    public Path safePath(ProductionArtifactVo file) {
        return deliveryChecks().safePath(file);
    }

    /** 在版本锁内校验并打开：这里只钉死新闻产物的键形状，字节来源交给产物服务（本地盘或对象存储）。 */
    public VideoFileVo openFile(HeronVideoVersion version, ProductionArtifactVo file) {
        return deliveryChecks().openFile(version, file);
    }

    /** 预览只开放画面与实际字幕；内部脚本、检查和快照不扩大读取范围。 */
    public static String requirePreviewKind(String kind) {
        return VideoProductionChecks.requirePreviewKind(kind);
    }

    /** 任一人工保留标记或失败证据都阻止新闻保留期清理。 */
    public boolean hasKeep(HeronProductionTask task, List<ProductionArtifactVo> files) {
        return deliveryChecks().hasKeep(task, files);
    }

    /** 模板自带资产锁：谁改模板谁用 script/tools/template-lock.mjs 重新生成 LOCK.json，不改部署配置。 */
    public Map<String, Object> lockedAssets(String templateKey) {
        return new VideoTemplateCatalog(properties).lockedAssets(templateKey);
    }

    /** 认领用：还没有可用模板时返回空表，让作品先落默认值；真正的拒绝留在生成闸。 */
    public Map<String, Object> lockedAssetsIfConfigured() {
        return new VideoTemplateCatalog(properties).lockedAssetsIfConfigured();
    }

    /** 可用模板：根目录下带 LOCK.json 的子目录，按名字排序，保证默认选择稳定。 */
    public List<String> availableTemplates() {
        return new VideoTemplateCatalog(properties).availableTemplates();
    }

    /**
     * 模板元信息：名字、说明与能力声明都写在模板自己的 template.json 里。
     * 线上限与场景类型是线内编辑选模板的依据——按名字前缀猜「这条线能用哪套」不算选择。
     */
    public record TemplateInfo(String key, String name, String description,
                               List<String> supportedLines, List<String> supportedSceneTypes,
                               String aspectRatio, Integer minDuration, Integer maxDuration,
                               TemplateStyle style, VisualMode visualMode) {

        /** 只关心名字与描述的调用方（运行回放、提示词摘要）用这个。 */
        public TemplateInfo(String key, String name, String description) {
            this(key, name, description, List.of(), List.of(), null, null, null, null, VisualMode.TWO_D);
        }

        /** 没声明视觉模式的模板都是 2D：3D 必须是显式声明，不能靠缺省猜出来。 */
        public TemplateInfo(String key, String name, String description,
                            List<String> supportedLines, List<String> supportedSceneTypes,
                            String aspectRatio, Integer minDuration, Integer maxDuration,
                            TemplateStyle style) {
            this(key, name, description, supportedLines, supportedSceneTypes,
                aspectRatio, minDuration, maxDuration, style, VisualMode.TWO_D);
        }

        /** 老模板没写 supportedLines 时按命名前缀推：news-data-* 是看板线，其余是解说线。 */
        public boolean supports(String line) {
            if (supportedLines == null || supportedLines.isEmpty()) {
                boolean dataBoard = key.startsWith("news-data-");
                return dataBoard == EditorialSelection.DATA_BOARD.equals(line);
            }
            return supportedLines.contains(line);
        }
    }

    /**
     * 风格：一套画面语法的身份。
     *
     * <p>叙事类型登记在风格上，不登记在模板上——一套画面语法能承载多种叙事，模板只是它的实现。
     * 叙事类型是选风格的硬依据：先有故事（知道这条片子讲什么），才知道该用哪套画面。
     */
    public record TemplateStyle(String key, String name, String label, String role,
                                List<String> narratives,
                                String bg, String fg, String accent) { }

    /**
     * 列出当前可用模板并读取各自 template.json 的元信息，供线内编辑选版式。
     *
     * <p>元信息读取失败只退回模板标识与空能力，不阻断选择；真正的拒绝留在生成闸。
     */
    public List<TemplateInfo> templateCatalog() {
        return new VideoTemplateCatalog(properties).templateCatalog();
    }

    private LocalDateTime now() { return LocalDateTime.now(clocks.getIfAvailable(Clock::systemUTC)); }
}
