package org.dromara.heron.article.workbench;

import org.dromara.heron.intake.topic.TopicSourceRef;
import org.dromara.heron.intake.topic.TopicFrozenSourceResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.TopicConsumerProperties;
import org.dromara.heron.intake.research.SourceType;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.workbench.ArticleArtifactService;
import org.dromara.heron.domain.HeronArticleArtifact;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.domain.HeronTopicDecision;
import org.dromara.heron.persistence.mapper.HeronArticleArtifactMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTopicDecisionMapper;
import org.dromara.heron.persistence.mapper.HeronTopicMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Topic 自动消费者：只从冻结的 Decision 启动共享 Run，不在这里抓网页或调模型。
 *
 * <p>旧 {@code ArticleAutoRunner} 仍负责槽位、发布开关、沙箱与外部回执；本服务只做
 * “选哪个 Decision、启动哪个 Run、Run 成功后取哪个冻结包”的适配。这样 Topic 选题
 * 与发布协调互不冒充，也不会在消费者里创建第二个 Project。
 *
 * <p>来源引用直接取冻结快照对齐后的 {@link TopicSourceRef}，不再为每条候选反查旧
 * HeronNewsCandidate 证据里的 URL/sourceId；上游来源号与选择器绑定留待 PR6 的 ResearchRef 统一。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TopicArticleConsumer {

    private static final int DECISION_SCAN_LIMIT = 30;
    /** 当前图文默认格式；SHADOW 必须与 LEGACY 用同一档案，默认档案即历史契约。 */
    public static final String DEFAULT_FORMAT_PROFILE = ArticleFormatProfile.DEFAULT_ID;

    private final TopicConsumerProperties policy;
    private final HeronTopicDecisionMapper decisions;
    private final HeronTopicMapper topics;
    private final TopicFrozenSourceResolver frozenSources;
    private final TopicArticleLaunchService launch;
    private final HeronProductionTaskMapper productions;
    private final HeronArticleVersionMapper versions;
    private final HeronArticleArtifactMapper artifacts;
    private final ArticleArtifactService articleArtifacts;

    public boolean enabled(String account) {
        return policy.articleTopicEnabled(account);
    }

    /** SHADOW 只允许并行观察，不代表该账号已经切到 V3 生产。 */
    public boolean shadowEnabled(String account) {
        return policy.articleShadowEnabled(account);
    }

    /**
     * 在当前账号的 ELIGIBLE 决策中选一条能恢复出 HTTPS 正文和选择器的来源。
     * 已被其他槽位占用的 Decision 会返回 409，继续扫描下一条，不生成第二套内容。
     */
    public Dispatch dispatch(String account, long actor, String imageProvider, Map<Long, String> selectors) {
        if (!enabled(account)) return null;
        return dispatchInternal(account, actor, imageProvider, selectors, null);
    }

    /**
     * SHADOW 启动：正式产出仍走 LEGACY，本 Run 只用于对照，不参与发布。
     *
     * <p>对照输入必须与 LEGACY 完全一致：同来源 URL、同 HTML 哈希、同账号、同正文选择器、
     * 同编辑标题、同图片提供方、同格式契约。标题用 LEGACY 本次采用的候选标题作为 Run 输入，
     * 项目仍绑定 Topic 身份；选择器或来源对不上时直接跳过，不把不同输入当成链路差异。
     */
    public Dispatch dispatchShadow(ShadowExpectation expectation, long actor, Map<Long, String> selectors) {
        if (expectation == null || !shadowEnabled(expectation.account())) return null;
        return dispatchInternal(expectation.account(), actor, expectation.imageProvider(), selectors, expectation);
    }

    private Dispatch dispatchInternal(String account, long actor, String imageProvider, Map<Long, String> selectors,
                                      ShadowExpectation expectation) {
        String requiredSourceUrl = expectation == null ? null : expectation.sourceUrl();
        List<HeronTopicDecision> eligible = decisions.selectList(QueryBuilder.lambda(HeronTopicDecision.class)
            .eq(HeronTopicDecision::getAccountId, account)
            .eq(HeronTopicDecision::getLine, "ARTICLE")
            .eq(HeronTopicDecision::getDecision, "ELIGIBLE")
            .orderByDesc(HeronTopicDecision::getCreateTime)
            .last("LIMIT " + DECISION_SCAN_LIMIT).build());
        for (HeronTopicDecision decision : eligible) {
            HeronTopic topic = topics.selectById(decision.getTopicId());
            if (topic == null) continue;
            SourceRef source = frozenSource(decision, selectors);
            if (source == null) continue;
            if (requiredSourceUrl != null && !requiredSourceUrl.equals(source.url())) continue;
            List<String> mismatches = new ArrayList<>();
            if (expectation != null) {
                if (!expectation.account().equals(decision.getAccountId())) continue;
                if (expectation.selector() != null && !expectation.selector().equals(source.selector())) {
                    // 选择器决定抽到的正文范围；不同范围不能当严格对照样本。
                    log.info("SHADOW 跳过：正文选择器不一致 decisionId={} expectedSourceId={}",
                        decision.getId(), expectation.sourceId());
                    continue;
                }
                if (!expectation.formatProfile().equals(DEFAULT_FORMAT_PROFILE)) mismatches.add("formatProfile");
            }
            String editorialTitle = expectation == null ? topic.getTitle() : expectation.editorialTitle().strip();
            try {
                TopicArticleLaunchService.Launch launched = expectation == null
                    ? launch.launch(decision.getId(),
                        new TopicArticleLaunchService.Command(editorialTitle, source.url(),
                            source.selector(), source.sourceId(), account, imageProvider, null,
                            null, SourceType.isNews(source.sourceType())
                                ? supplements(decision, source.url(), selectors) : List.of()), actor)
                    : launch.launchShadow(decision.getId(),
                        new TopicArticleLaunchService.Command(editorialTitle, source.url(),
                            source.selector(), source.sourceId(), account, imageProvider,
                            expectation.sourceHtmlSha256(), expectation.formatProfile(), List.of()), actor);
                log.info("Topic 自动消费者已启动 account={} decisionId={} projectId={} runId={} shadow={}",
                    account, decision.getId(), launched.projectId(), launched.runId(), expectation != null);
                return new Dispatch(launched.projectId(), launched.runId(), launched.reservationId(),
                    source.sourceId(), editorialTitle, source.url(), decision.getId(), decision.getSnapshotItemId(),
                    mismatches.isEmpty() ? "FULL" : "PARTIALLY_MATCHED", List.copyOf(mismatches));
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

    /**
     * 从冻结快照对齐来源引用；选择器按上游来源号匹配配置。Topic-only 来源暂无上游来源号时，
     * 选择器为空，由下游证据门禁拒绝，不在消费者里反查旧候选证据补齐。
     *
     * <p>非新闻来源不抓 HTML：按来源类型取证据条目，URL 与选择器都可以没有，证据定位在条目 id 上。
     */
    private SourceRef frozenSource(HeronTopicDecision decision, Map<Long, String> selectors) {
        String sourceType = SourceType.fromTopicSource(decision.getSourceType());
        if (!SourceType.isNews(sourceType)) {
            TopicSourceRef ref = frozenSources.firstOfType(decision.getTopicId(), decision.getSnapshotItemId(), sourceType);
            return ref == null ? null : new SourceRef(ref.sourceId(), ref.url(), null, sourceType);
        }
        for (TopicSourceRef ref : frozenSources.refs(decision.getTopicId(), decision.getSnapshotItemId())) {
            if (!TopicFrozenSourceResolver.isHttps(ref.url())) continue;
            String selector = ref.sourceId() == null || selectors == null ? null : selectors.get(ref.sourceId());
            if (selector == null || selector.isBlank()) continue;
            return new SourceRef(ref.sourceId(), ref.url(), selector, sourceType);
        }
        return null;
    }

    private record SourceRef(Long sourceId, String url, String selector, String sourceType) { }

    /**
     * 同一冻结快照里的其他独立 HTTPS 来源作为补充研究材料（最多 2 个）。
     *
     * <p>只取配置了正文选择器的来源；没有选择器就无法稳定抽正文，宁可少一个来源，
     * 也不把导航栏当“第二份证据”。转载/同 URL 去重，独立发布方数量由语料层按发布方统计。
     */
    private List<ArticleLaunchService.SourceSpec> supplements(HeronTopicDecision decision, String primaryUrl,
                                                             Map<Long, String> selectors) {
        if (selectors == null || selectors.isEmpty()) return List.of();
        List<ArticleLaunchService.SourceSpec> extras = new ArrayList<>();
        Set<String> urls = new HashSet<>();
        urls.add(primaryUrl);
        for (TopicSourceRef ref : frozenSources.refs(decision.getTopicId(), decision.getSnapshotItemId())) {
            if (extras.size() >= 2) break;
            if (ref.sourceId() == null || !TopicFrozenSourceResolver.isHttps(ref.url())) continue;
            String selector = selectors.get(ref.sourceId());
            if (selector == null || selector.isBlank()) continue;
            if (!urls.add(ref.url())) continue;
            extras.add(new ArticleLaunchService.SourceSpec(ref.url(), selector, ref.sourceId(), ref.publisher()));
        }
        return List.copyOf(extras);
    }

    public record Dispatch(long projectId, long runId, long reservationId, Long sourceId,
                           String title, String url, long decisionId, Long snapshotItemId,
                           String matchStatus, List<String> mismatches) { }

    /**
     * SHADOW 对照的冻结输入。字段必须来自 LEGACY 本次实际执行值，不能在这里重新选题或改标题。
     *
     * @param account         账号别名
     * @param sourceUrl       LEGACY 已取证的正文地址
     * @param sourceHtmlSha256 LEGACY 取证响应哈希；V3 抓取不一致时直接失败
     * @param selector        正文 CSS 选择器
     * @param editorialTitle  LEGACY 采用的编辑标题；V3 Run 使用同一标题
     * @param imageProvider   图片提供方
     * @param formatProfile   格式契约标识；当前固定 default-v1
     * @param sourceId        LEGACY 命中的来源 ID，仅用于诊断
     */
    public record ShadowExpectation(String account, String sourceUrl, String sourceHtmlSha256,
                                    String selector, String editorialTitle, String imageProvider,
                                    String formatProfile, long sourceId) { }

    public record RunState(String status, Long versionId, Long workId, String contentSha256,
                           String bundleSha256, byte[] archive, String content, String failureCode) { }
}
