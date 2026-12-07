package org.dromara.heron.content.topic;

import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.core.util.IdUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.kernel.support.NewsDedup;
import org.dromara.heron.domain.EditorialDecision;
import org.dromara.heron.domain.EditorialSelection;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.domain.HeronTopicDecision;
import org.dromara.heron.domain.HeronTopicReservation;
import org.dromara.heron.domain.HeronTopicSource;
import org.dromara.heron.domain.bo.ProductionSubmitBo;
import org.dromara.heron.domain.vo.NewsWorkVo;
import org.dromara.heron.domain.vo.ProductionReceiptVo;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTopicMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSourceMapper;
import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.content.source.NewsSourceFetcher;
import org.dromara.heron.studio.production.NewsWorkServiceImpl;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Topic → Vibe 共享 Run 的唯一启动应用服务。
 *
 * <p>与图文入口同一条原则：认领、候选/作品创建与 Run 入队在同一事务；消费者只做
 * Topic 身份到既有 Vibe 生产契约的适配，不抓网页、不调模型、不复制一套视频 DAG。
 * 输入快照由 {@link ProductionSubmitBo.TopicBinding} 冻结，发布复盘可回到不可变
 * Snapshot / Decision / Reservation。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TopicVibeLaunchService {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int SOURCE_LIMIT = 10;

    private final TopicDecisionService decisions;
    private final TopicReservationService reservations;
    private final HeronTopicMapper topics;
    private final HeronTopicSourceMapper sources;
    private final HeronNewsCandidateMapper candidates;
    private final HeronProductionTaskMapper tasks;
    private final NewsWorkServiceImpl newsWork;
    private final IRunTaskService runTasks;
    private final NewsSourceFetcher fetcher;

    /**
     * 从冻结 VIDEO 决策启动一条 Vibe Run。
     *
     * @param decisionId 决策 ID
     * @param command    可选标题/来源覆盖；账号必须与 Decision 一致
     * @param actor      操作者
     */
    @Transactional(rollbackFor = Exception.class)
    public Launch launch(long decisionId, Command command, long actor) {
        HeronTopicDecision decision = decisions.requireEligible(decisionId,
            command == null ? null : command.accountId());
        if (!"VIDEO".equalsIgnoreCase(decision.getLine())) {
            throw new HeronBusinessException(409, "topic_vibe_line", "该决策不是 VIDEO 产品线");
        }
        HeronTopic topic = topics.selectById(decision.getTopicId());
        if (topic == null) {
            throw new HeronBusinessException(404, "topic_not_available", "主题不存在");
        }
        HeronTopicReservation reservation = reservations.claimDecision(decisionId, actor);
        SourceRef source = sourceFor(topic.getId(), command == null ? null : command.url());
        String title = command != null && command.title() != null && !command.title().isBlank()
            ? command.title().strip() : topic.getTitle();
        long sourceId = command != null && command.sourceId() != null ? command.sourceId() : source.sourceId();
        HeronNewsCandidate candidate = createCandidate(topic, decision, source, title, sourceId, actor);
        EditorialSelection selection = new EditorialSelection(
            EditorialSelection.NEWS_EXPLAINER,
            candidate.getId(),
            null,
            false,
            EditorialSelection.LineStyle.EXPLAINER,
            decision.getAngle(),
            List.of(source.url() == null || source.url().isBlank() ? topic.getTitle() : source.url()));
        NewsWorkVo work = newsWork.claimForAuto(selection, actor);
        // project_id 是 Topic 认领的通用归属列；Vibe 没有 article_project，用作品 ID 作为稳定锚点。
        reservations.consume(reservation.getId(), work.getId(), topic.getId(), actor);
        ProductionReceiptVo receipt = newsWork.generateForAuto(work.getId(),
            "topic-vibe:" + decisionId, new EditorialDecision(
                "PUBLISH", EditorialSelection.NEWS_EXPLAINER,
                "Topic 冻结决策 " + decisionId, decision.getAngle(), candidate.getId()),
            selection, new ProductionSubmitBo.TopicBinding(decision.getSnapshotId(),
                decision.getSnapshotItemId(), decision.getId(), reservation.getId()));
        // Vibe 没有 video_project 聚合，用作品 ID 作为稳定 project_id；DAG 的阶段节点要求
        // project_id 非空，且 RunTaskServiceImpl 在空项目下会静默不建节点。
        HeronProductionTask task = tasks.selectById(receipt.taskId());
        if (task == null) {
            throw new HeronBusinessException(500, "topic_vibe_task", "Vibe Run 创建后不可见");
        }
        task.setProjectId(work.getId());
        task.setRunNo(1);
        task.setRunKind("topic-vibe");
        if (tasks.updateById(task) != 1) {
            throw new HeronBusinessException(500, "topic_vibe_task", "Vibe Run 归属写入失败");
        }
        runTasks.planPipelineTask(task);
        log.info("Topic Vibe 已启动 decisionId={} reservationId={} workId={} runId={}",
            decisionId, reservation.getId(), work.getId(), receipt.taskId());
        return new Launch(work.getId(), receipt.taskId(), reservation.getId(), candidate.getId());
    }

    private HeronNewsCandidate createCandidate(HeronTopic topic, HeronTopicDecision decision,
                                               SourceRef source, String title, long sourceId, long actor) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronNewsCandidate candidate = new HeronNewsCandidate();
        candidate.setId(IdUtil.getSnowflakeNextId());
        candidate.setTitle(title);
        candidate.setSummary(source.body() != null && !source.body().isBlank()
            ? source.body() : (source.title() == null || source.title().isBlank() ? title : source.title()));
        candidate.setSourceKind(null);
        candidate.setDedupKey(DigestUtil.sha256Hex("topic-vibe:" + decision.getId()));
        candidate.setNormalizedTitle(NewsDedup.normalizedTitle(title));
        candidate.setHitCount(1L);
        candidate.setHeatScore(0L);
        candidate.setFirstSeenAt(now);
        candidate.setLastSeenAt(now);
        candidate.setEvidence(evidenceJson(title, source, sourceId, now));
        candidate.setCreateBy(actor);
        candidate.setUpdateBy(actor);
        candidate.setCreateTime(now);
        candidate.setUpdateTime(now);
        if (candidates.insert(candidate) != 1) {
            throw new HeronBusinessException(500, "topic_vibe_candidate", "Vibe 候选创建失败");
        }
        return candidate;
    }

    private String evidenceJson(String title, SourceRef source, long sourceId, LocalDateTime now) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("title", title);
        item.put("summary", source.body() == null || source.body().isBlank()
            ? (source.title() == null ? title : source.title()) : source.body());
        item.put("content", source.body());
        item.put("sourceId", sourceId > 0 ? String.valueOf(sourceId) : "");
        item.put("sourceUrl", source.url());
        item.put("sourceItemId", source.sourceItemId());
        item.put("fetchedAt", now.toString());
        item.put("manual", false);
        item.put("topicOnly", true);
        return JSON.writeValueAsString(Map.of(
            "items", List.of(item),
            "evidenceTruncated", false));
    }

    /**
     * 选一条可追溯的 HTTPS 来源；优先使用 Topic 来源绑定过的旧候选证据里的 sourceId。
     * 没有来源 URL 时仍允许启动，但 sourceId 为 0，后续证据门禁会明确拦住不可核验的稿子。
     */
    private SourceRef sourceFor(long topicId, String preferredUrl) {
        List<HeronTopicSource> rows = sources.selectList(QueryBuilder.lambda(HeronTopicSource.class)
            .eq(HeronTopicSource::getTopicId, topicId)
            .isNotNull(HeronTopicSource::getUrl)
            .orderByDesc(HeronTopicSource::getPublishedAt)
            .orderByDesc(HeronTopicSource::getId)
            .last("LIMIT " + SOURCE_LIMIT).build());
        HeronTopicSource chosen = null;
        if (preferredUrl != null && preferredUrl.matches("https://\\S+")) {
            chosen = rows.stream().filter(row -> preferredUrl.equals(row.getUrl())).findFirst().orElse(null);
        }
        if (chosen == null) {
            for (HeronTopicSource row : rows) {
                if (row.getUrl() != null && row.getUrl().matches("https://\\S+")) {
                    chosen = row;
                    break;
                }
            }
        }
        if (chosen == null) {
            return new SourceRef(preferredUrl != null && preferredUrl.matches("https://\\S+") ? preferredUrl : "",
                null, null, null, 0L);
        }
        String url = preferredUrl != null && preferredUrl.matches("https://\\S+") ? preferredUrl : chosen.getUrl();
        return new SourceRef(url, chosen.getTitle(), bodyText(url), chosen.getSourceItemId(), sourceId(chosen));
    }

    /**
     * Topic 聚合只落标题与链接，必须在启动 Vibe 前抓一次正文；只把正文写进不可变候选证据，
     * 不落临时文件，也不在消费者里重复抓取。抓取失败保留标题级证据，由证据门禁拒绝发布，
     * 而不是静默让模型补写不存在的数字或引语。
     */
    private String bodyText(String url) {
        try {
            var body = fetcher.fetchArticle(java.net.URI.create(url));
            String text = org.jsoup.Jsoup.parse(body.html()).text().strip();
            if (text.isBlank()) return null;
            int max = 8000;
            return text.length() <= max ? text : text.substring(0, max);
        } catch (RuntimeException e) {
            log.warn("Topic Vibe 正文抓取失败，退回标题级证据 url={} reason={}", url, e.toString());
            return null;
        }
    }

    private long sourceId(HeronTopicSource source) {
        if (source.getLegacyCandidateId() == null) return 0L;
        HeronNewsCandidate legacy = candidates.selectById(source.getLegacyCandidateId());
        if (legacy == null || legacy.getEvidence() == null) return 0L;
        try {
            JsonNode items = JSON.readTree(legacy.getEvidence()).path("items");
            for (JsonNode item : items) {
                if (source.getUrl() != null && source.getUrl().equals(item.path("sourceUrl").asString(""))) {
                    long id = item.path("sourceId").asLong(0);
                    if (id > 0) return id;
                }
            }
        } catch (RuntimeException e) {
            log.debug("Topic Vibe 来源证据不可解析 sourceId={} reason={}", source.getId(), e.toString());
        }
        return 0L;
    }

    /**
     * @param title     可选标题覆盖；空时用 Topic 标题
     * @param sourceId  可选旧新闻来源 ID
     * @param url       可选正文链接覆盖；空时取 Topic 最新来源
     * @param accountId 账号；必须与 Decision 一致
     */
    public record Command(String title, Long sourceId, String url, String accountId) {
    }

    public record Launch(long workId, long runId, long reservationId, long candidateId) {
    }

    private record SourceRef(String url, String title, String body, String sourceItemId, long sourceId) {
    }
}
