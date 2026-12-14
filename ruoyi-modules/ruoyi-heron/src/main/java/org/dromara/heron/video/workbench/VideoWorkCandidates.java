package org.dromara.heron.video.workbench;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.*;
import org.dromara.heron.domain.bo.NewsCandidateBo;
import org.dromara.heron.domain.bo.NewsCandidateQuery;
import org.dromara.heron.domain.bo.VideoWorkQuery;
import org.dromara.heron.domain.vo.NewsCandidateVo;
import org.dromara.heron.domain.vo.VideoWorkVo;
import org.dromara.heron.video.director.ProfileRegistry;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
import org.dromara.heron.persistence.mapper.HeronNewsWorkMapper;
import org.dromara.heron.kernel.support.NewsDedup;
import org.dromara.heron.kernel.support.HeronAccessService;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.dromara.heron.video.workbench.VideoWorkSupport.LANE;
import static org.dromara.heron.video.workbench.VideoWorkSupport.conflict;
import static org.dromara.heron.video.workbench.VideoWorkSupport.invalid;
import static org.dromara.heron.video.workbench.VideoWorkSupport.text;

/** 候选入库与认领、作品列表：自 {@link VideoWorkServiceImpl} 原样拆出，事务由门面注解开启。 */
final class VideoWorkCandidates {
    private final HeronNewsCandidateMapper candidateMapper;
    private final HeronNewsWorkMapper workMapper;
    private final HeronAccessService access;
    private final VideoWorkSupport support;

    VideoWorkCandidates(HeronNewsCandidateMapper candidateMapper, HeronNewsWorkMapper workMapper,
                        HeronAccessService access, VideoWorkSupport support) {
        this.candidateMapper = candidateMapper;
        this.workMapper = workMapper;
        this.access = access;
        this.support = support;
    }

    PageResult<NewsCandidateVo> candidates(NewsCandidateQuery query) {
        access.requirePermission("heron:newsCandidate:list");
        var wrapper = QueryBuilder.lambda(HeronNewsCandidate.class).likeIfText(HeronNewsCandidate::getTitle, query.getTitle())
            .betweenParams(HeronNewsCandidate::getLastSeenAt, query.getParams(), "beginLastSeenAt", "endLastSeenAt")
            .orderByDesc(HeronNewsCandidate::getLastSeenAt, HeronNewsCandidate::getId).build();
        if (query.getClaimed() != null) {
            if (query.getClaimed()) wrapper.isNotNull(HeronNewsCandidate::getClaimedBy);
            else wrapper.isNull(HeronNewsCandidate::getClaimedBy);
        }
        Page<NewsCandidateVo> page = candidateMapper.selectVoPage(query.build(), wrapper);
        return PageResult.build(page.getRecords(), page.getTotal());
    }

    NewsCandidateVo candidate(long candidateId) {
        access.requirePermission("heron:newsCandidate:query");
        NewsCandidateVo vo = candidateMapper.selectVoById(candidateId);
        if (vo == null) throw new HeronAccessException();
        return vo;
    }

    NewsCandidateVo addManual(NewsCandidateBo bo) {
        access.requirePermission("heron:newsCandidate:manual");
        if (bo == null) throw invalid("手工输入不能为空");
        text(bo.getTitle(), 200, "标题");
        text(bo.getSummary(), 16000, "摘要");
        String title = bo.getTitle().strip();
        String summary = bo.getSummary().replace("\r\n", "\n").replace('\r', '\n').strip();
        String normalized = NewsDedup.normalizedTitle(title);
        if (normalized.isEmpty() || normalized.length() > 200) throw invalid("规范化标题为空或过长");
        String key = DigestUtil.sha256Hex(normalized);
        String contentHash = DigestUtil.sha256Hex(normalized + "\n" + summary);
        support.lockLane();
        HeronNewsCandidate candidate = candidateMapper.selectOne(QueryBuilder.lambda(HeronNewsCandidate.class)
            .eq(HeronNewsCandidate::getDedupKey, key).build());
        if (candidate == null) {
            var recent = candidateMapper.selectList(QueryBuilder.lambda(HeronNewsCandidate.class)
                .ge(HeronNewsCandidate::getLastSeenAt, support.now().minusHours(48))
                .orderByDesc(HeronNewsCandidate::getLastSeenAt, HeronNewsCandidate::getId).last("LIMIT 5000").build());
            candidate = recent.stream().filter(c -> NewsDedup.sameNews(normalized, c.getNormalizedTitle()))
                .findFirst().orElse(null);
        }
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("sourceId", null);
        evidence.put("sourceUrl", null);
        evidence.put("manual", true);
        evidence.put("fetchedAt", support.now().toString());
        evidence.put("title", title);
        evidence.put("summary", summary);
        evidence.put("sourceItemId", contentHash);
        evidence.put("contentSha256", contentHash);
        if (candidate == null) {
            candidate = MapstructUtils.convert(bo, HeronNewsCandidate.class);
            candidate.setId(IdUtil.getSnowflakeNextId());
            candidate.setTitle(title);
            candidate.setSummary(summary);
            candidate.setNormalizedTitle(normalized);
            candidate.setDedupKey(key);
            candidate.setHitCount(1L);
            candidate.setHeatScore(1L);
            candidate.setFirstSeenAt(support.now());
            candidate.setLastSeenAt(support.now());
            candidate.setEvidence(JsonUtils.toJsonString(Map.of("items", List.of(evidence), "evidenceTruncated", false)));
            candidate.setCreateBy(access.requireActor());
            candidate.setUpdateBy(access.requireActor());
            candidate.setCreateTime(support.now());
            candidate.setUpdateTime(support.now());
            if (candidateMapper.insert(candidate) != 1) throw conflict("candidate_write", "候选保存失败");
        } else {
            candidate = candidateMapper.lockById(candidate.getId());
            var merged = NewsDedup.merge(candidate.getEvidence(), evidence,
                (stored, incoming) -> contentHash.equals(stored.get("contentSha256")) && Boolean.TRUE.equals(stored.get("manual")));
            candidateMapper.lambda().set(HeronNewsCandidate::getEvidence, merged.evidence())
                .set(HeronNewsCandidate::getHitCount,
                    merged.repeated() ? candidate.getHitCount() : Math.addExact(candidate.getHitCount(), 1L))
                .set(HeronNewsCandidate::getHeatScore,
                    merged.repeated() ? candidate.getHeatScore() : Math.addExact(candidate.getHeatScore(), 1L))
                .set(HeronNewsCandidate::getLastSeenAt, support.now()).set(HeronNewsCandidate::getUpdateBy, access.requireActor())
                .set(HeronNewsCandidate::getUpdateTime, support.now()).eq(HeronNewsCandidate::getId, candidate.getId()).update();
        }
        return candidateMapper.selectVoById(candidate.getId());
    }

    VideoWorkVo claim(long candidateId) {
        access.requirePermission("heron:newsCandidate:claim");
        return claimAs(candidateId, access.requireActor(), false);
    }

    /** 自动模式认领：后台线程没有会话，用系统账号；标记 auto_publish=0 交给自动发布扫描。 */
    VideoWorkVo claimForAuto(long candidateId, long actor) {
        return claimAs(candidateId, actor, true, null);
    }

    /**
     * 自动线认领：候选、模板、数据源、叙事角度来自同一次线内编辑，
     * 认领只是把它们落成一个作品，不再自己挑任何东西。
     */
    VideoWorkVo claimForAuto(EditorialSelection selection, long actor) {
        long candidateId = selection.candidateId() != null
            ? selection.candidateId()
            : placeholderCandidate(selection, actor);
        return claimAs(candidateId, actor, true, selection.templateId());
    }

    /**
     * 自动线的补偿：认领成功但提交失败时，把作品与候选从「本次尝试占用」里放出来。
     *
     * <p>不释放会怎样：候选的 claimed_by 一直挂着，建池查询过滤 `claimed_by is null`，
     * 这条候选从此再也不会被选中——失败一次就等于永久拉黑，且没有任何报错。
     *
     * <p>只回收「没产出过版本」的作品：已经出过片子的作品不能因为一次重试失败就被清掉认领。
     */
    void abandonAuto(long workId) {
        HeronNewsWork work = workMapper.selectById(workId);
        if (work == null || work.getCurrentVersionId() != null) {
            return;
        }
        Long candidateId = work.getCandidateId();
        workMapper.lambda().set(HeronNewsWork::getActiveTaskId, null)
            .set(HeronNewsWork::getUpdateBy, work.getOwnerId())
            .set(HeronNewsWork::getUpdateTime, support.now())
            .eq(HeronNewsWork::getId, workId)
            .isNull(HeronNewsWork::getCurrentVersionId).update();
        if (candidateId == null) {
            return;
        }
        candidateMapper.lambda().set(HeronNewsCandidate::getClaimedBy, null)
            .set(HeronNewsCandidate::getClaimedAt, null)
            .set(HeronNewsCandidate::getActiveTaskId, null)
            .set(HeronNewsCandidate::getUpdateBy, work.getOwnerId())
            .set(HeronNewsCandidate::getUpdateTime, support.now())
            .eq(HeronNewsCandidate::getId, candidateId)
            .eq(HeronNewsCandidate::getClaimedBy, work.getOwnerId())
            .isNull(HeronNewsCandidate::getPublishedAt).update();
    }

    /**
     * 数据看板线的候选概念是数据集，没有新闻候选可认领。
     * 这里建一条占位候选承载证据与出处，让作品与版本仍挂在同一条链上——
     * shortcut: 占位候选不进入热榜池，靠 publishedAt 由作品发布时回填。
     */
    private long placeholderCandidate(EditorialSelection selection, long actor) {
        HeronNewsCandidate placeholder = new HeronNewsCandidate();
        placeholder.setId(IdUtil.getSnowflakeNextId());
        String title = "数据看板 · " + selection.dataSourceKey();
        placeholder.setTitle(title);
        // 占位候选同样要满足候选表的 NOT NULL 契约：dedup_key 唯一、normalized_title 非空。
        // dedup_key 由候选 ID 派生，保证每次占位互不覆盖——占位候选不进热榜池，不参与去重。
        placeholder.setDedupKey(DigestUtil.sha256Hex("data-board:" + placeholder.getId()));
        placeholder.setNormalizedTitle(NewsDedup.normalizedTitle(title));
        placeholder.setSourceKind(HeronNewsCandidate.SOURCE_DATA_BOARD);
        placeholder.setSummary("数据看板线由数据集驱动，非新闻候选");
        placeholder.setEvidence(JsonUtils.toJsonString(java.util.Map.of("items", java.util.List.of())));
        placeholder.setHitCount(1L);
        placeholder.setHeatScore(0L);
        placeholder.setFirstSeenAt(support.now());
        placeholder.setLastSeenAt(support.now());
        placeholder.setCreateBy(actor);
        placeholder.setUpdateBy(actor);
        placeholder.setCreateTime(support.now());
        placeholder.setUpdateTime(support.now());
        if (candidateMapper.insert(placeholder) != 1) throw conflict("claim_failed", "数据看板候选创建失败");
        return placeholder.getId();
    }

    /** 总编辑已定线时由调用方给死模板，覆盖配置里的默认模板。 */
    VideoWorkVo claimForAuto(long candidateId, long actor, String templateKey) {
        return claimAs(candidateId, actor, true, templateKey);
    }

    private VideoWorkVo claimAs(long candidateId, long actor, boolean auto) {
        return claimAs(candidateId, actor, auto, null);
    }

    private VideoWorkVo claimAs(long candidateId, long actor, boolean auto, String forcedTemplate) {
        support.lockLane();
        HeronNewsCandidate candidate = candidateMapper.lockById(candidateId);
        if (candidate == null) throw new HeronAccessException();
        support.assertTopicGate(candidate);
        HeronNewsWork existing = workMapper.byCandidate(candidateId);
        if (existing != null) {
            if (existing.getOwnerId() != actor) throw conflict("already_claimed", "候选已被其他用户认领");
            return support.workView(existing);
        }
        if (candidate.getClaimedBy() != null) throw conflict("already_claimed", "候选已被认领");
        HeronNewsWork work = new HeronNewsWork();
        work.setId(IdUtil.getSnowflakeNextId());
        work.setCandidateId(candidateId);
        work.setOwnerId(actor);
        work.setTitle(candidate.getTitle());
        work.setDraft(candidate.getSummary());
        work.setRevision(1L);
        work.setNextVersion(1);
        work.setAutoPublish(auto ? "0" : "1");
        work.setTemplateKey(auto && forcedTemplate != null && !forcedTemplate.isBlank()
            ? forcedTemplate : EditorialSelection.LineStyle.EXPLAINER);
        work.setVoiceKey(ProfileRegistry.DEFAULT_VOICE);
        work.setCreateBy(actor);
        work.setUpdateBy(actor);
        work.setCreateTime(support.now());
        work.setUpdateTime(support.now());
        if (workMapper.insert(work) != 1) throw conflict("claim_failed", "作品创建失败");
        if (candidateMapper.lambda().set(HeronNewsCandidate::getClaimedBy, actor).set(HeronNewsCandidate::getClaimedAt, support.now())
            .set(HeronNewsCandidate::getUpdateBy, actor).set(HeronNewsCandidate::getUpdateTime, support.now())
            .eq(HeronNewsCandidate::getId, candidateId).isNull(HeronNewsCandidate::getClaimedBy).updateCount() != 1) {
            throw conflict("already_claimed", "候选已被认领");
        }
        return support.workView(work);
    }

    PageResult<VideoWorkVo> queryPageList(VideoWorkQuery query) {
        access.requirePermission("heron:newsWork:list");
        var wrapper = QueryBuilder.lambda(HeronNewsWork.class).likeIfText(HeronNewsWork::getTitle, query.getTitle())
            .eqIfPresent(HeronNewsWork::getCandidateId, query.getCandidateId())
            .eq(!access.hasAllScope(LANE), HeronNewsWork::getOwnerId, access.requireActor())
            .betweenParams(HeronNewsWork::getUpdateTime, query.getParams(), "beginUpdateTime", "endUpdateTime")
            .orderByDesc(HeronNewsWork::getUpdateTime, HeronNewsWork::getId).build();
        Page<VideoWorkVo> page = workMapper.selectVoPage(query.build(), wrapper);
        page.getRecords().forEach(support::enrichWork);
        return PageResult.build(page.getRecords(), page.getTotal());
    }

    VideoWorkVo queryById(long workId) { return support.workView(support.requireWork(workId, "query")); }
}
