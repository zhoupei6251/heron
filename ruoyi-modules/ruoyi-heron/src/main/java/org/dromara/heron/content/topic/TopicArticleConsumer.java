package org.dromara.heron.content.topic;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.TopicConsumerProperties;
import org.dromara.heron.content.article.application.ArticleArtifactService;
import org.dromara.heron.domain.HeronArticleArtifact;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.domain.HeronTopicDecision;
import org.dromara.heron.domain.HeronTopicSource;
import org.dromara.heron.persistence.mapper.HeronArticleArtifactMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTopicDecisionMapper;
import org.dromara.heron.persistence.mapper.HeronTopicMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSourceMapper;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.List;
import java.util.Map;

/**
 * Topic 自动消费者：只从冻结的 Decision 启动共享 Run，不在这里抓网页或调模型。
 *
 * <p>旧 {@code ArticleAutoRunner} 仍负责槽位、发布开关、沙箱与外部回执；本服务只做
 * “选哪个 Decision、启动哪个 Run、Run 成功后取哪个冻结包”的适配。这样 Topic 选题
 * 与发布协调互不冒充，也不会在消费者里创建第二个 Project。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TopicArticleConsumer {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int DECISION_SCAN_LIMIT = 30;

    private final TopicConsumerProperties policy;
    private final HeronTopicDecisionMapper decisions;
    private final HeronTopicMapper topics;
    private final HeronTopicSourceMapper sources;
    private final HeronNewsCandidateMapper candidates;
    private final TopicArticleLaunchService launch;
    private final HeronProductionTaskMapper productions;
    private final HeronArticleVersionMapper versions;
    private final HeronArticleArtifactMapper artifacts;
    private final ArticleArtifactService articleArtifacts;

    public boolean enabled(String account) {
        return policy.articleTopicEnabled(account);
    }

    /**
     * 在当前账号的 ELIGIBLE 决策中选一条能恢复出 HTTPS 正文和选择器的来源。
     * 已被其他槽位占用的 Decision 会返回 409，继续扫描下一条，不生成第二套内容。
     */
    public Dispatch dispatch(String account, long actor, String imageProvider, Map<Long, String> selectors) {
        if (!enabled(account)) return null;
        List<HeronTopicDecision> eligible = decisions.selectList(QueryBuilder.lambda(HeronTopicDecision.class)
            .eq(HeronTopicDecision::getAccountId, account)
            .eq(HeronTopicDecision::getLine, "ARTICLE")
            .eq(HeronTopicDecision::getDecision, "ELIGIBLE")
            .orderByDesc(HeronTopicDecision::getCreateTime)
            .last("LIMIT " + DECISION_SCAN_LIMIT).build());
        for (HeronTopicDecision decision : eligible) {
            HeronTopic topic = topics.selectById(decision.getTopicId());
            if (topic == null) continue;
            SourceRef source = sourceFor(topic.getId(), selectors);
            if (source == null) continue;
            try {
                TopicArticleLaunchService.Launch launched = launch.launch(decision.getId(),
                    new TopicArticleLaunchService.Command(topic.getTitle(), source.url(),
                        source.selector(), source.sourceId(), account, imageProvider), actor);
                log.info("Topic 自动消费者已启动 account={} decisionId={} projectId={} runId={}",
                    account, decision.getId(), launched.projectId(), launched.runId());
                return new Dispatch(launched.projectId(), launched.runId(), launched.reservationId(),
                    source.sourceId(), topic.getTitle(), source.url());
            } catch (HeronBusinessException e) {
                // 认领冲突/已被消费属于正常的并发结果；来源错误则继续找下一条。
                log.debug("Topic 决策暂不可启动 decisionId={} code={} reason={}",
                    decision.getId(), e.getCode(), e.getMessage());
            }
        }
        return null;
    }

    /**
     * 读取共享 Run 的最终版本与冻结包；只有 succeeded 才返回可发布状态。
     */
    public RunState state(long executionRunId) {
        HeronProductionTask task = productions.selectById(executionRunId);
        if (task == null) return new RunState("missing", null, null, null, null, null, null, "run_missing");
        if ("failed".equals(task.getStatus()) || "cancelled".equals(task.getStatus())) {
            return new RunState(task.getStatus(), null, null, null, null, null, null, task.getErrorCode());
        }
        if (!"succeeded".equals(task.getStatus())) {
            return new RunState(task.getStatus(), null, null, null, null, null, null, null);
        }
        if (task.getVersionId() == null) {
            return new RunState("succeeded", null, null, null, null, null, null, "version_missing");
        }
        HeronArticleVersion version = versions.selectById(task.getVersionId());
        if (version == null) {
            return new RunState("succeeded", task.getVersionId(), null, null, null, null, null, "version_missing");
        }
        HeronArticleArtifact bundle = artifacts.selectOne(QueryBuilder.lambda(HeronArticleArtifact.class)
            .eq(HeronArticleArtifact::getVersionId, version.getId())
            .eq(HeronArticleArtifact::getKind, "RENDER")
            .eq(HeronArticleArtifact::getStatus, "AVAILABLE")
            .orderByDesc(HeronArticleArtifact::getId)
            .last("LIMIT 1").build());
        if (bundle == null) {
            return new RunState("succeeded", version.getId(), version.getWorkId(),
                version.getContentSha256(), null, null, version.getContentSnapshot(), "bundle_missing");
        }
        try {
            byte[] archive = articleArtifacts.read(bundle.getId());
            return new RunState("succeeded", version.getId(), version.getWorkId(),
                version.getContentSha256(), bundle.getSha256(), archive, version.getContentSnapshot(), null);
        } catch (RuntimeException e) {
            return new RunState("succeeded", version.getId(), version.getWorkId(),
                version.getContentSha256(), bundle.getSha256(), null, version.getContentSnapshot(),
                "bundle_unreadable");
        }
    }

    private SourceRef sourceFor(long topicId, Map<Long, String> selectors) {
        if (selectors == null || selectors.isEmpty()) return null;
        List<HeronTopicSource> sourceRows = sources.selectList(QueryBuilder.lambda(HeronTopicSource.class)
            .eq(HeronTopicSource::getTopicId, topicId)
            .isNotNull(HeronTopicSource::getUrl)
            .orderByDesc(HeronTopicSource::getPublishedAt)
            .orderByDesc(HeronTopicSource::getId)
            .last("LIMIT 10").build());
        for (HeronTopicSource source : sourceRows) {
            Long sourceId = sourceId(source);
            if (sourceId == null) continue;
            String selector = selectors.get(sourceId);
            if (selector == null || selector.isBlank()) continue;
            try {
                URI uri = URI.create(source.getUrl());
                if ("https".equals(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null) {
                    return new SourceRef(sourceId, source.getUrl(), selector);
                }
            } catch (IllegalArgumentException ignored) {
                // 非法来源不阻断同主题的其他可追溯条目。
            }
        }
        return null;
    }

    /** 旧候选证据里保存原采集 sourceId；TopicSource 本身不复制采集器内部主键。 */
    private Long sourceId(HeronTopicSource source) {
        if (source.getLegacyCandidateId() == null) return null;
        HeronNewsCandidate candidate = candidates.selectById(source.getLegacyCandidateId());
        if (candidate == null || candidate.getEvidence() == null) return null;
        try {
            JsonNode items = JSON.readTree(candidate.getEvidence()).path("items");
            for (JsonNode item : items) {
                if (source.getUrl().equals(item.path("sourceUrl").asString(""))) {
                    long id = item.path("sourceId").asLong(0);
                    return id > 0 ? id : null;
                }
            }
        } catch (RuntimeException e) {
            log.debug("Topic 来源候选证据不可解析 sourceId={} reason={}", source.getId(), e.toString());
        }
        return null;
    }

    private record SourceRef(long sourceId, String url, String selector) { }

    public record Dispatch(long projectId, long runId, long reservationId, long sourceId,
                           String title, String url) { }

    public record RunState(String status, Long versionId, Long workId, String contentSha256,
                           String bundleSha256, byte[] archive, String content, String failureCode) { }
}
