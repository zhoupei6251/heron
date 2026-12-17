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
import org.dromara.heron.intake.research.SourceType;
import org.dromara.heron.domain.EditorialStory;
import tools.jackson.databind.JsonNode;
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

        long topicId = decision.getTopicId();
        Long snapshotItemId = decision.getSnapshotItemId();
        String sourceType = SourceType.fromTopicSource(decision.getSourceType());
        Route route = Route.of(sourceType, command == null ? null : command.genre());

        TopicLaunchGuards.requireConsistent("title", command == null ? null : command.title(), topic.getTitle());
        Long requestedSourceId = command == null ? null : command.sourceId();

        // 先按来源类型解析冻结证据并校验：非新闻来源不要求 HTTPS 正文 / FETCHED，也不因缺 URL 被拒。
        Resolved resolved = resolve(route, decision, sourceType, topicId, snapshotItemId, command, requestedSourceId);
        TopicLaunchGuards.requireConsistent("url", command == null ? null : command.url(),
            resolved.source() == null ? null : resolved.source().url());
        TopicLaunchGuards.requireConsistent("sourceId",
            requestedSourceId == null ? null : String.valueOf(requestedSourceId),
            resolved.source() == null || resolved.source().sourceId() == null
                ? null : String.valueOf(resolved.source().sourceId()));

        HeronTopicReservation reservation = reservations.claimDecision(decisionId, actor);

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

        HeronNewsCandidate candidate = createCandidate(topic, decision, resolved, actor);
        EditorialSelection selection = resolved.selection(candidate.getId(), decision.getAngle());
        EditorialDecision editorial = new EditorialDecision("PUBLISH", route.line,
            "Topic 冻结决策 " + decisionId, decision.getAngle(), candidate.getId(),
            selection.opportunityId());
        VideoWorkVo work = newsWork.claimForAuto(selection, actor);

        // 认领绑定视频项目；同项目重试幂等，换项目冲突由 reservation.consume 保证。
        reservations.consume(reservation.getId(), project.getId(), topicId, actor);

        ProductionReceiptVo receipt = newsWork.generateForAuto(work.getId(),
            "topic-vibe:" + decisionId, editorial, selection,
            new ProductionSubmitBo.TopicBinding(decision.getSnapshotId(),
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

        log.info("Topic Vibe 已启动 decisionId={} reservationId={} projectId={} runId={} sourceType={} route={}",
            decisionId, reservation.getId(), project.getId(), receipt.taskId(), sourceType, route.line);
        return new Launch(project.getId(), receipt.taskId(), reservation.getId(), candidate.getId(), false);
    }

    /**
     * 来源类型/人工题材 → 视频生产路径。来源类型决定证据形态，人工题材可显式指定但必须与证据自洽。
     */
    private record Route(String line, String sourceType) {
        static Route of(String sourceType, String requestedGenre) {
            String derived = switch (sourceType) {
                case SourceType.DATASET -> EditorialSelection.DATA_BOARD;
                case SourceType.TREND -> EditorialSelection.TREND_INSIGHT;
                case SourceType.KNOWLEDGE_PACK -> EditorialSelection.KNOWLEDGE_EXPLAINER;
                default -> EditorialSelection.NEWS_EXPLAINER;
            };
            if (requestedGenre == null || requestedGenre.isBlank()) {
                return new Route(derived, sourceType);
            }
            String genre = normalizeGenre(requestedGenre);
            if (!genre.equals(derived)) {
                throw new HeronBusinessException(409, "topic_vibe_genre_mismatch",
                    "人工指定题材 " + genre + " 与冻结来源类型 " + sourceType + " 不一致：不能换用另一类证据生产");
            }
            return new Route(genre, sourceType);
        }

        private static String normalizeGenre(String requested) {
            String value = requested.strip().toUpperCase(java.util.Locale.ROOT);
            return switch (value) {
                case EditorialSelection.NEWS_EXPLAINER, "NEWS" -> EditorialSelection.NEWS_EXPLAINER;
                case EditorialSelection.DATA_BOARD, "DATASET", "DATA" -> EditorialSelection.DATA_BOARD;
                case EditorialSelection.TREND_INSIGHT, "TREND" -> EditorialSelection.TREND_INSIGHT;
                case EditorialSelection.KNOWLEDGE_EXPLAINER, "KNOWLEDGE", "KNOWLEDGE_PACK" ->
                    EditorialSelection.KNOWLEDGE_EXPLAINER;
                default -> throw new HeronBusinessException(400, "topic_vibe_genre_invalid",
                    "未登记的 Vibe 视频题材：" + requested + "；可选 "
                        + "NEWS_EXPLAINER/DATA_BOARD/TREND_INSIGHT/KNOWLEDGE_EXPLAINER");
            };
        }
    }

    /** 解析后的冻结证据：来源引用、知识包选定条目或数据看板策划结论。 */
    private record Resolved(Route route, TopicSourceRef source, List<String> entryIds, JsonNode frozenStory,
                            String dataSourceKey) {
        EditorialSelection selection(long candidateId, String angle) {
            return switch (route.line()) {
                case EditorialSelection.NEWS_EXPLAINER -> new EditorialSelection(EditorialSelection.NEWS_EXPLAINER,
                    candidateId, null, true, EditorialSelection.LineStyle.EXPLAINER, angle, evidenceEntryIds(source));
                case EditorialSelection.TREND_INSIGHT -> new EditorialSelection(EditorialSelection.TREND_INSIGHT,
                    candidateId, dataSourceKey == null ? source.sourceItemId().strip() : dataSourceKey, false,
                    EditorialSelection.LineStyle.TREND, angle, List.of());
                case EditorialSelection.KNOWLEDGE_EXPLAINER -> new EditorialSelection(
                    EditorialSelection.KNOWLEDGE_EXPLAINER, candidateId,
                    dataSourceKey == null ? source.sourceItemId().strip() : dataSourceKey, false,
                    EditorialSelection.LineStyle.KNOWLEDGE, angle, entryIds);
                case EditorialSelection.DATA_BOARD -> dataBoardSelection(candidateId, angle);
                default -> throw new HeronBusinessException(400, "topic_vibe_genre_invalid", "不支持的视频题材：" + route.line());
            };
        }

        private EditorialSelection dataBoardSelection(long candidateId, String angle) {
            JsonNode frozen = frozenStory == null ? JSON.createObjectNode() : frozenStory;
            String key = frozen.path("dataSourceKey").asString("").strip();
            if (key.isBlank()) key = source.sourceItemId().strip();
            String style = frozen.path("templateId").asString(EditorialSelection.LineStyle.DATA_BOARD).strip();
            if (!EditorialSelection.LineStyle.DATA_BOARD.equals(style)
                && !EditorialSelection.LineStyle.DATA_BOARD_3D.equals(style)) {
                style = EditorialSelection.LineStyle.DATA_BOARD;
            }
            String storyAngle = frozen.path("storyAngle").asString("").strip();
            EditorialStory story = parseStory(frozen.path("story"));
            if (story == null) {
                throw new HeronBusinessException(409, "topic_vibe_story_missing",
                    "数据看板选题的冻结策划结论（videoSelection.story）无效：" + key);
            }
            Long opportunityId = frozen.path("opportunityId").isNumber()
                ? frozen.path("opportunityId").asLong() : null;
            EditorialSelection.Opportunity opportunity = opportunityOf(frozen.path("opportunity"));
            return new EditorialSelection(EditorialSelection.DATA_BOARD, candidateId, key,
                frozen.path("digest").asBoolean(false), style,
                storyAngle.isBlank() ? angle : storyAngle, List.of(), opportunityId, opportunity, story);
        }

        private static EditorialSelection.Opportunity opportunityOf(JsonNode node) {
            if (node == null || !node.isObject() || node.isEmpty()) return null;
            return new EditorialSelection.Opportunity(
                node.path("opportunityId").isNumber() ? node.path("opportunityId").asLong() : null,
                node.path("sourceKey").asString(""),
                node.path("headline").asString(""),
                node.path("signals").asString(""),
                node.path("windowPoints").asInt(0),
                node.path("expectedDataSha256").asString(""),
                node.path("shape").asString(""),
                node.path("cadence").asString(""),
                node.path("metricKey").asString(""));
        }
    }

    private Resolved resolve(Route route, HeronTopicDecision decision, String sourceType, long topicId,
                             Long snapshotItemId, Command command, Long requestedSourceId) {
        switch (sourceType) {
            case SourceType.NEWS -> {
                TopicSourceRef source = frozenSources.firstHttps(topicId, snapshotItemId);
                if (source == null || !TopicFrozenSourceResolver.isHttps(source.url())) {
                    throw new HeronBusinessException(400, "topic_source_url_missing",
                        "冻结快照里没有可追溯的 HTTPS 正文来源：请先在选题来源补齐 HTTPS 链接后再启动视频");
                }
                requireFetchedBody(topicId, source);
                return new Resolved(route, source, List.of(), null, null);
            }
            case SourceType.TREND -> {
                TopicSourceRef source = frozenSources.firstOfType(topicId, snapshotItemId, SourceType.TREND);
                requireSource(source, sourceType);
                return new Resolved(route, source, List.of(), null, null);
            }
            case SourceType.KNOWLEDGE_PACK -> {
                TopicSourceRef source = frozenSources.firstOfType(topicId, snapshotItemId, SourceType.KNOWLEDGE_PACK);
                requireSource(source, sourceType);
                TopicFrozenSourceResolver.KnowledgeSelection knowledge = frozenSources.knowledgeSelection(
                    topicId, snapshotItemId, source.sourceItemId());
                if (knowledge.entryIds().isEmpty()) {
                    throw new HeronBusinessException(400, "topic_source_entries_missing",
                        "知识包选题没有条目选择记录：" + source.sourceItemId()
                            + "；请先解析知识包来源选定条目，不把整包当证据");
                }
                return new Resolved(route, source, knowledge.entryIds(), null, null);
            }
            case SourceType.DATASET -> {
                TopicSourceRef source = frozenSources.firstOfType(topicId, snapshotItemId, SourceType.DATASET);
                requireSource(source, sourceType);
                JsonNode frozen = frozenStory(decision);
                EditorialStory story = frozen == null ? null : parseStory(frozen.path("story"));
                if (story == null) {
                    throw new HeronBusinessException(409, "topic_vibe_story_missing",
                        "数据集选题进入 DATA_BOARD 需要冻结的故事策划结论（videoSelection.story）；"
                            + "请先为决策 " + decision.getId() + " 生成数据看板策划结论再启动");
                }
                return new Resolved(route, source, List.of(), frozen, null);
            }
            default -> throw new HeronBusinessException(400, "research_source_type", "未知研究来源类型: " + sourceType);
        }
    }

    private static EditorialStory parseStory(JsonNode node) {
        if (node == null || !node.isObject() || node.isEmpty()) return null;
        EditorialStory story = EditorialStory.fromJson(node);
        if (story == null || !EditorialStory.SCHEMA_VERSION.equals(story.schemaVersion())
            || story.oneLine() == null || story.oneLine().isBlank()
            || story.narrative() == null || story.narrative().isBlank()) {
            return null;
        }
        return story;
    }

    private static JsonNode frozenStory(HeronTopicDecision decision) {
        JsonNode reason = decision.getReasonJson() == null || decision.getReasonJson().isBlank()
            ? null : readJson(decision.getReasonJson());
        if (reason == null) return null;
        JsonNode selection = reason.path("videoSelection");
        return selection.isObject() && !selection.isEmpty() ? selection : null;
    }

    private static JsonNode readJson(String raw) {
        try {
            return JSON.readTree(raw);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static void requireSource(TopicSourceRef source, String sourceType) {
        if (source == null || source.sourceItemId() == null || source.sourceItemId().isBlank()) {
            throw new HeronBusinessException(400,
                "topic_source_evidence_missing",
                "冻结快照里没有 " + sourceType + " 来源条目：请先为选题补齐可追溯的证据来源后再启动视频");
        }
    }

    private Launch idempotent(HeronVideoProject project) {
        HeronProductionTask run = productions.selectByProject(project.getId()).stream()
            .findFirst()
            .orElse(null);
        return new Launch(project.getId(), run == null ? null : run.getId(),
            project.getTopicReservationId(), null, true);
    }

    private HeronNewsCandidate createCandidate(HeronTopic topic, HeronTopicDecision decision,
                                               Resolved resolved, long actor) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        String title = topic.getTitle();
        TopicSourceRef source = resolved.source();
        String publisher = source == null || source.publisher() == null || source.publisher().isBlank()
            ? title : source.publisher();
        HeronNewsCandidate candidate = new HeronNewsCandidate();
        candidate.setId(IdUtil.getSnowflakeNextId());
        candidate.setTitle(title);
        candidate.setSummary(publisher);
        candidate.setSourceKind(null);
        candidate.setDedupKey(DigestUtil.sha256Hex("topic-vibe:" + decision.getId()));
        candidate.setNormalizedTitle(NewsDedup.normalizedTitle(title));
        candidate.setHitCount(1L);
        candidate.setHeatScore(0L);
        candidate.setFirstSeenAt(now);
        candidate.setLastSeenAt(now);
        candidate.setEvidence(evidenceJson(title, resolved, now));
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

    /**
     * 冻结证据条目：新闻/趋势/数据看板单条来源；知识包每条选定条目一条，供写稿只引用选定范围。
     * {@code content} 保持 null：正文由执行阶段按来源类型读取/抓取，不在启动服务里出网。
     */
    private String evidenceJson(String title, Resolved resolved, LocalDateTime now) {
        TopicSourceRef source = resolved.source();
        List<Map<String, Object>> items = new java.util.ArrayList<>();
        if (resolved.entryIds().isEmpty()) {
            items.add(evidenceItem(title, source, null, resolved.dataSourceKey(), now));
        } else {
            for (String entryId : resolved.entryIds()) {
                items.add(evidenceItem(title, source, entryId, source == null ? null : source.sourceItemId(), now));
            }
        }
        return JSON.writeValueAsString(Map.of(
            "items", items,
            "evidenceTruncated", false));
    }

    private static Map<String, Object> evidenceItem(String title, TopicSourceRef source, String entryId,
                                                    String sourceKey, LocalDateTime now) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("title", title);
        item.put("summary", source == null || source.publisher() == null ? title : source.publisher());
        item.put("content", null);
        item.put("sourceId", source == null || source.sourceId() == null ? "" : String.valueOf(source.sourceId()));
        item.put("sourceUrl", source == null ? null : source.url());
        item.put("sourceItemId", source == null ? null : source.sourceItemId());
        if (sourceKey != null && !sourceKey.isBlank()) item.put("sourceKey", sourceKey);
        if (entryId != null) item.put("entryId", entryId);
        item.put("fetchedAt", now.toString());
        item.put("manual", false);
        item.put("topicOnly", false);
        return item;
    }

    /**
     * @param title     可选标题一致性校验；留空采用冻结主题标题，不一致拒绝
     * @param sourceId  可选旧新闻来源 ID 一致性校验；不一致拒绝
     * @param url       可选正文链接一致性校验；留空采用冻结来源地址，不一致拒绝
     * @param accountId 账号；必须与 Decision 一致
     */
    public record Command(String title, Long sourceId, String url, String accountId, String genre) {
        /** 未指定题材时按冻结来源类型路由。 */
        public Command(String title, Long sourceId, String url, String accountId) {
            this(title, sourceId, url, accountId, null);
        }
    }

    /**
     * @param reused true=复用已有项目/Run（同一决策重复启动，200 幂等）；false=本次新建
     */
    public record Launch(long projectId, long runId, long reservationId, Long candidateId, boolean reused) {
    }
}
