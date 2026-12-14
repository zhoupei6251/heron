package org.dromara.heron.video.workbench;

import org.dromara.heron.intake.topic.TopicLaunchGuards;
import org.dromara.heron.intake.topic.TopicSourceRef;
import org.dromara.heron.intake.topic.TopicReservationService;
import org.dromara.heron.intake.topic.TopicFrozenSourceResolver;
import org.dromara.heron.intake.topic.TopicDecisionService;
import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.domain.EditorialDecision;
import org.dromara.heron.domain.EditorialSelection;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.domain.HeronTopicSource;
import org.dromara.heron.domain.HeronTopicDecision;
import org.dromara.heron.domain.HeronTopicReservation;
import org.dromara.heron.domain.HeronVideoProject;
import org.dromara.heron.domain.bo.ProductionSubmitBo;
import org.dromara.heron.domain.enums.VideoProjectOrigin;
import org.dromara.heron.domain.enums.VideoProjectStatus;
import org.dromara.heron.domain.vo.VideoWorkVo;
import org.dromara.heron.domain.vo.ProductionReceiptVo;
import org.dromara.heron.intake.research.ArticleResearchPackage;
import org.dromara.heron.kernel.support.NewsDedup;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTopicMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSourceMapper;
import org.dromara.heron.persistence.mapper.HeronVideoProjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Topic → VideoProject → 既有 Vibe 生产契约的唯一启动应用服务。
 *
 * <p>认领、视频项目创建与 Run 入队在同一事务：任何一步失败都不会留下半消费的认领或空项目。
 * 标题、来源与证据引用一律取自冻结快照/决策；请求里带的旧字段只做一致性校验，
 * 不一致直接拒绝，不能覆盖冻结证据。本服务不调模型、不抓网页，外部副作用全部留在执行节点内。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TopicVibeLaunchService {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PROJECT_CONFIG_EMPTY = "{}";

    private final TopicDecisionService decisions;
    private final TopicReservationService reservations;
    private final HeronTopicMapper topics;
    private final HeronNewsCandidateMapper candidates;
    private final HeronProductionTaskMapper tasks;
    private final HeronVideoProjectMapper videoProjects;
    private final HeronProductionTaskMapper productions;
    private final VideoWorkServiceImpl newsWork;
    private final IRunTaskService runTasks;
    private final TopicFrozenSourceResolver frozenSources;
    private final HeronTopicSourceMapper topicSources;

    @Transactional(rollbackFor = Exception.class)
    public Launch launch(long decisionId, Command command, long actor) {
        String requestAccount = command == null ? null : command.accountId();
        HeronTopicDecision decision = decisions.requireEligible(decisionId, requestAccount);
        TopicLaunchGuards.requireLine(decision, "VIDEO");
        TopicLaunchGuards.requireRouteConsistent(decision);

        HeronTopic topic = topics.selectById(decision.getTopicId());
        if (topic == null) throw new HeronBusinessException(404, "topic_not_available", "主题不存在");

        // 幂等：同一决策已启动过，返回原项目与 Run，不消费第二份认领、不建第二个项目。
        HeronVideoProject existing = videoProjects.selectOne(QueryBuilder.lambda(HeronVideoProject.class)
            .eq(HeronVideoProject::getTopicDecisionId, decisionId).build());
        if (existing != null) {
            return idempotent(existing);
        }

        HeronTopicReservation reservation = reservations.claimDecision(decisionId, actor);

        TopicSourceRef source = frozenSources.firstHttps(decision.getTopicId(), decision.getSnapshotItemId());
        requireFetchedBody(decision.getTopicId(), source);

        TopicLaunchGuards.requireConsistent("title", command == null ? null : command.title(), topic.getTitle());
        TopicLaunchGuards.requireConsistent("url", command == null ? null : command.url(),
            source == null ? null : source.url());
        Long requestedSourceId = command == null ? null : command.sourceId();
        TopicLaunchGuards.requireConsistent("sourceId",
            requestedSourceId == null ? null : String.valueOf(requestedSourceId),
            source == null || source.sourceId() == null ? null : String.valueOf(source.sourceId()));

        HeronVideoProject project = new HeronVideoProject();
        project.setId(IdUtil.getSnowflakeNextId());
        project.setOwnerId(actor);
        project.setTitle(topic.getTitle());
        project.setTopic(decision.getAngle());
        project.setDescription(null);
        project.setOriginType(VideoProjectOrigin.topic.name());
        project.setOriginRefId(decision.getSnapshotItemId());
        project.setStatus(VideoProjectStatus.draft.name());
        project.setAccountId(decision.getAccountId());
        project.setAngleHash(decision.getAngleHash());
        project.setTopicSnapshotId(decision.getSnapshotId());
        project.setTopicDecisionId(decision.getId());
        project.setTopicReservationId(reservation.getId());
        project.setProjectConfig(PROJECT_CONFIG_EMPTY);
        project.setRevision(0L);
        videoProjects.insert(project);

        List<String> evidenceIds = evidenceEntryIds(source);
        HeronNewsCandidate candidate = createCandidate(topic, decision, source, actor);
        EditorialSelection selection = new EditorialSelection(
            EditorialSelection.NEWS_EXPLAINER, candidate.getId(), null, true,
            EditorialSelection.LineStyle.EXPLAINER, decision.getAngle(), evidenceIds);
        VideoWorkVo work = newsWork.claimForAuto(selection, actor);

        // 认领绑定视频项目；同项目重试幂等，换项目冲突由 reservation.consume 保证。
        reservations.consume(reservation.getId(), project.getId(), topic.getId(), actor);

        ProductionReceiptVo receipt = newsWork.generateForAuto(work.getId(),
            "topic-vibe:" + decisionId, new EditorialDecision(
                "PUBLISH", EditorialSelection.NEWS_EXPLAINER,
                "Topic 冻结决策 " + decisionId, decision.getAngle(), candidate.getId()),
            selection, new ProductionSubmitBo.TopicBinding(decision.getSnapshotId(),
                decision.getSnapshotItemId(), decision.getId(), reservation.getId()));

        HeronProductionTask task = tasks.selectById(receipt.taskId());
        if (task == null) throw new HeronBusinessException(500, "topic_vibe_task", "Vibe Run 创建后不可见");
        task.setProjectId(project.getId());
        task.setRunNo(1);
        task.setRunKind("topic-vibe");
        if (tasks.updateById(task) != 1) {
            throw new HeronBusinessException(500, "topic_vibe_task", "Vibe Run 归属写入失败");
        }
        runTasks.planPipelineTask(task);

        project.setLegacyWorkId(work.getId());
        project.setActiveRunId(task.getId());
        project.setStatus(VideoProjectStatus.running.name());
        videoProjects.updateById(project);

        log.info("Topic Vibe 已启动 decisionId={} reservationId={} projectId={} runId={}",
            decisionId, reservation.getId(), project.getId(), receipt.taskId());
        return new Launch(project.getId(), receipt.taskId(), reservation.getId(), candidate.getId(), false);
    }

    private Launch idempotent(HeronVideoProject project) {
        HeronProductionTask run = productions.selectByProject(project.getId()).stream()
            .findFirst()
            .orElse(null);
        return new Launch(project.getId(), run == null ? null : run.getId(),
            project.getTopicReservationId(), null, true);
    }

    private HeronNewsCandidate createCandidate(HeronTopic topic, HeronTopicDecision decision,
                                               TopicSourceRef source, long actor) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        String title = topic.getTitle();
        HeronNewsCandidate candidate = new HeronNewsCandidate();
        candidate.setId(IdUtil.getSnowflakeNextId());
        candidate.setTitle(title);
        candidate.setSummary(source == null || source.publisher() == null || source.publisher().isBlank()
            ? title : source.publisher());
        candidate.setSourceKind(null);
        candidate.setDedupKey(DigestUtil.sha256Hex("topic-vibe:" + decision.getId()));
        candidate.setNormalizedTitle(NewsDedup.normalizedTitle(title));
        candidate.setHitCount(1L);
        candidate.setHeatScore(0L);
        candidate.setFirstSeenAt(now);
        candidate.setLastSeenAt(now);
        candidate.setEvidence(evidenceJson(title, source, now));
        candidate.setCreateBy(actor);
        candidate.setUpdateBy(actor);
        candidate.setCreateTime(now);
        candidate.setUpdateTime(now);
        if (candidates.insert(candidate) != 1) {
            throw new HeronBusinessException(500, "topic_vibe_candidate", "Vibe 候选创建失败");
        }
        return candidate;
    }

    /**
     * 证据条目 ID 归一：与 {@code EditorialLineEditor.evidenceIds} 同一口径——优先
     * {@code sourceItemId}，缺省回落 {@code sourceUrl}。匹配侧（{@code FrozenArticleService}）
     * 只认这一种证据条目身份；候选 ID 不进 {@code sourceEvidenceIds}，避免两套 ID 双轨错配。
     */
    private static List<String> evidenceEntryIds(TopicSourceRef source) {
        String itemId = source == null ? null : source.sourceItemId();
        if (itemId != null && !itemId.isBlank()) {
            return List.of(itemId.strip());
        }
        String url = source == null ? null : source.url();
        if (url != null && !url.isBlank()) {
            return List.of(url.strip());
        }
        throw new HeronBusinessException(400, "topic_vibe_source_evidence_missing",
            "冻结快照里没有可定位正文的证据条目：请先在选题来源补齐来源条目 ID 或正文链接");
    }

    /** 生成入口闸：冻结来源的正文没抓完（bodyStatus 不是 FETCHED）就拒绝启动，不让标题占位静默开拍。 */
    private void requireFetchedBody(long topicId, TopicSourceRef source) {
        String itemId = source == null || source.sourceItemId() == null ? "" : source.sourceItemId().strip();
        HeronTopicSource row = itemId.isEmpty() ? null : topicSources.selectOne(QueryBuilder.lambda(HeronTopicSource.class)
            .eq(HeronTopicSource::getTopicId, topicId)
            .eq(HeronTopicSource::getSourceItemId, itemId).build());
        if (row != null && ArticleResearchPackage.BODY_FETCHED.equals(row.getBodyStatus())) {
            return;
        }
        throw new HeronBusinessException(409, "topic_vibe_evidence_body_pending",
            "选题 " + topicId + " 的来源条目「" + (itemId.isEmpty() ? "未登记" : itemId) + "」正文状态为 "
                + (row == null ? "缺失" : row.getBodyStatus()) + "，须为 FETCHED：先补抓正文再启动 Vibe");
    }

    /** 走到这里已过 {@link #requireFetchedBody}：正文可按 sourceItemId 取到，所以不是 topicOnly 占位。 */
    private String evidenceJson(String title, TopicSourceRef source, LocalDateTime now) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("title", title);
        item.put("summary", source == null || source.publisher() == null ? title : source.publisher());
        item.put("content", null);
        item.put("sourceId", source == null || source.sourceId() == null ? "" : String.valueOf(source.sourceId()));
        item.put("sourceUrl", source == null ? null : source.url());
        item.put("sourceItemId", source == null ? null : source.sourceItemId());
        item.put("fetchedAt", now.toString());
        item.put("manual", false);
        item.put("topicOnly", false);
        return JSON.writeValueAsString(Map.of(
            "items", List.of(item),
            "evidenceTruncated", false));
    }

    /**
     * @param title     可选标题一致性校验；留空采用冻结主题标题，不一致拒绝
     * @param sourceId  可选旧新闻来源 ID 一致性校验；不一致拒绝
     * @param url       可选正文链接一致性校验；留空采用冻结来源地址，不一致拒绝
     * @param accountId 账号；必须与 Decision 一致
     */
    public record Command(String title, Long sourceId, String url, String accountId) {
    }

    /**
     * @param reused true=复用已有项目/Run（同一决策重复启动，200 幂等）；false=本次新建
     */
    public record Launch(long projectId, long runId, long reservationId, Long candidateId, boolean reused) {
    }
}
