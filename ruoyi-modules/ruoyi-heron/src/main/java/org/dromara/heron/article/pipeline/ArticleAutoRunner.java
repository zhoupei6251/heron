package org.dromara.heron.article.pipeline;

import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.article.publish.ArticleSandboxPublisher;
import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.ArticleAutoProperties;
import org.dromara.heron.config.properties.ArticleClaimProperties;
import org.dromara.heron.article.workbench.ArticlePublishAdmissionService;
import org.dromara.heron.article.workbench.ArticleClaimProjectionService;
import org.dromara.heron.article.claim.ArticleClaimAuditService;
import org.dromara.heron.article.publish.PublishLeaseService;
import org.dromara.heron.article.publish.account.PublishSessionService;
import org.dromara.heron.article.publish.toutiao.ArticlePublishService;
import org.dromara.heron.article.publish.toutiao.PublishDispatcher;
import org.dromara.heron.article.publish.toutiao.ToutiaoPublisher;
import org.dromara.heron.article.workbench.TopicArticleConsumer;
import org.dromara.heron.domain.*;
import org.dromara.heron.persistence.mapper.*;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.intake.source.NewsSourceFetcher;
import org.dromara.heron.kernel.schedule.HeronScheduleRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import jakarta.annotation.PostConstruct;
import java.net.URI;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 图文自动槽位：只用已有采集池，先取证后生产，外部提交前落账。 */
@Slf4j
@Service
@EnableConfigurationProperties(ArticleAutoProperties.class)
public class ArticleAutoRunner {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int GRAY_COUNT = 3;
    /** 原站正文页先取足量 HTML 再按选择器抽正文，避免 12k 截断把文章尾部切掉。 */
    static final int ARTICLE_MAX_HTML_CODE_POINTS = 60000;
    private static final Set<String> UNSETTLED = Set.of("submitting", "unknown", "submitted", "topic_queued", "topic_running");
    private final ArticleAutoProperties policy;
    private final HeronArticleAutoRunMapper runs;
    private final HeronNewsCandidateMapper candidates;
    private final HeronNewsSourceMapper sources;
    private final HeronArticleWorkMapper works;
    private final HeronArticleVersionMapper versions;
    private final NewsSourceFetcher fetcher;
    private final ArticleAutoContent content;
    private final ArticleBundleService bundles;
    private final ArticleSandboxPublisher sandbox;
    private final ToutiaoPublisher publisher;
    private final PublishLeaseService lease;
    private final ArticlePublishService publishService;
    private final PublishDispatcher dispatcher;
    private final PublishSessionService sessions;
    private final TransactionTemplate tx;
    private final HeronScheduleRegistry schedule;
    private final ArticlePublishAdmissionService publishAdmission;
    /** 自动槽位 cron；默认 {@code "-"} 表示不注册，只有部署显式配置才跑。 */
    @Value("${heron.news.auto.cron:-}")
    private String autoCron = "-";
    /** 旧构造签名保留给单元测试；Spring 运行时注入 Claim 审计服务。 */
    @Autowired(required = false)
    private ArticleClaimAuditService claimAudits;
    /** Spring 运行时把自动槽位投影到 图文项目、Run、证据、视觉与审稿；单测不注入。 */
    @Autowired(required = false)
    private ArticleClaimProjectionService claimProjection;
    /** TOPIC 模式的可选消费者；LEGACY 单测不注入，保持旧路径可独立验证。 */
    @Autowired(required = false)
    private TopicArticleConsumer topicConsumer;
    /** 图源链启动校验；LEGACY 单测不注入时跳过。 */
    @Autowired(required = false)
    private ArticleImageSources imageSources;

    public ArticleAutoRunner(ArticleAutoProperties policy, HeronArticleAutoRunMapper runs, HeronNewsCandidateMapper candidates,
                             HeronNewsSourceMapper sources, HeronArticleWorkMapper works, HeronArticleVersionMapper versions,
                             NewsSourceFetcher fetcher, ArticleAutoContent content, ArticleBundleService bundles,
                             ArticleSandboxPublisher sandbox, ToutiaoPublisher publisher, PublishLeaseService lease,
                             PlatformTransactionManager manager,
                             HeronScheduleRegistry schedule, ArticlePublishAdmissionService publishAdmission,
                             ArticlePublishService publishService, PublishDispatcher dispatcher,
                             PublishSessionService sessions) {
        this.policy = policy;
        this.runs = runs;
        this.candidates = candidates;
        this.sources = sources;
        this.works = works;
        this.versions = versions;
        this.fetcher = fetcher;
        this.content = content;
        this.bundles = bundles;
        this.sandbox = sandbox;
        this.publisher = publisher;
        this.lease = lease;
        this.publishService = publishService;
        this.dispatcher = dispatcher;
        this.sessions = sessions;
        this.schedule = schedule;
        this.publishAdmission = publishAdmission;
        tx = new TransactionTemplate(manager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 可配置 UTC+8 Cron，默认不执行；未决外部提交只查结果，不占用新内容或跨槽重发。 */
    @PostConstruct
    public void start() {
        schedule.cron("article-auto", autoCron, ZoneId.of("Asia/Shanghai"),
            () -> tick(now().truncatedTo(ChronoUnit.MINUTES)));
        if (imageSources != null) {
            imageSources.requireChain(policy.imageProviderChain(), "heron.news.auto.image-providers");
            imageSources.requireChain(policy.imageProviderKnowledgeChain(),
                "heron.news.auto.image-providers-knowledge");
        }
    }

    void tick(LocalDateTime slot) {
        if (!policy.isEnabled()) return;
        String account = policy.getAccount();
        if (account == null || !account.matches("[a-z][a-z0-9-]{0,63}") || policy.getOwnerId() <= 0 || policy.getSources().isEmpty()) {
            log.warn("图文自动槽位未启动：账号别名、所有者或逐源正文选择器未配置 slot={}", slot);
            return;
        }
        var unsettled = runs.selectOne(QueryBuilder.lambda(HeronArticleAutoRun.class).eq(HeronArticleAutoRun::getAccount, account)
            .in(HeronArticleAutoRun::getStatus, UNSETTLED).last("LIMIT 1").build());
        if (unsettled != null) {
            reconcile(unsettled);
            return;
        }
        try {
            if (lease.isBusy(account)) {
                log.info("图文自动槽位跳过：平台发布账号正在执行其他发布/对账 account={} slot={}", account, slot);
                return;
            }
        } catch (HeronBusinessException e) {
            log.warn("图文自动槽位跳过：发布租约不可用 account={} code={}", account, e.getCode());
            return;
        }
        try {
            // 登录态过期时不再白产一篇稿，也不反复开浏览器试探；等人工 bootstrap/verify。
            sessions.requireUsable(account, null);
        } catch (HeronBusinessException e) {
            log.warn("图文自动槽位跳过：平台登录态不可用 account={} code={}", account, e.getCode());
            return;
        }
        refreshShadowReports(account);
        releaseStalePreparation(account);
        var ready = runs.selectOne(QueryBuilder.lambda(HeronArticleAutoRun.class)
            .eq(HeronArticleAutoRun::getAccount, account).eq(HeronArticleAutoRun::getStatus, "ready")
            .gt(HeronArticleAutoRun::getUpdateTime, now().minusMinutes(20))
            .orderByDesc(HeronArticleAutoRun::getId).last("LIMIT 1").build());
        if (ready != null) {
            var version = versions.selectById(ready.getVersionId());
            if (version != null && Objects.equals(version.getWorkId(), ready.getWorkId())) {
                if (ready.getPublishAttemptId() != null) {
                    try {
                        dispatcher.dispatch(ready.getPublishAttemptId(), 0L);
                    } catch (HeronBusinessException e) {
                        log.info("图文自动槽位等待 outbox 重试 runId={} attemptId={} code={}",
                            ready.getId(), ready.getPublishAttemptId(), e.getCode());
                    }
                    return;
                }
                log.info("图文自动槽位重试已冻结未发布内容 runId={} slot={}", ready.getId(), slot);
                enqueue(ready, version.getContentSnapshot(), ready.getSourceId());
                return;
            }
        }
        var run = new HeronArticleAutoRun();
        run.setId(IdUtil.getSnowflakeNextId());
        run.setAccount(account);
        run.setSlotTime(slot.truncatedTo(ChronoUnit.MINUTES));
        run.setStatus("producing");
        audit(run);
        try {
            tx.executeWithoutResult(t -> insert(runs.insert(run)));
        } catch (DuplicateKeyException e) {
            log.info("图文自动槽位已占用或账号仍在处理 slot={} account={}", slot, account);
            return;
        }
        try {
            if (topicConsumer != null && topicConsumer.enabled(account)) {
                dispatchTopic(run);
                return;
            }
            Hit hit = choose(slot);
            if (hit == null) {
                finish(run, "skipped", null, null, "article_auto_empty_pool", "选题闸：没有符合来源、正文及域名去重条件的热点");
                return;
            }
            registerHit(run, hit);
            var evidence = fetcher.fetchArticle(hit.url(), true, ArticleAutoRunner.ARTICLE_MAX_HTML_CODE_POINTS);
            if (evidence.url() == null || !"https".equals(URI.create(evidence.url()).getScheme())) {
                throw rejected("article_auto_source_url", "正文取证闸：来源没有可追溯的 HTTPS 正文地址");
            }
            // SHADOW 必须在 LEGACY 取证之后启动：两边绑定同一 URL、同一 HTML 哈希、
            // 同一选择器与同一编辑标题，否则不同选题/不同页面会被误读成 与 LEGACY 的内容差异。
            dispatchShadow(run, hit, evidence.url(), evidence.htmlSha256());
            var draft = content.generate(hit.candidate().getTitle(), evidence, hit.selector(),
                policy.imageProviderChain(), policy.imageProviderKnowledgeChain(), policy.getAccount());
            byte[] archive = bundles.build(draft.article(), draft.picks(), draft.qualityReport());
            if (archive.length > ArticleSandboxPublisher.MAX_BUNDLE_BYTES) throw rejected("article_auto_bundle_large", "成稿包超过 8 MiB");
            freeze(run, hit, evidence, draft, archive);
            enqueue(run, draft.article().toString(), hit.sourceId());
        } catch (RuntimeException e) {
            if (e instanceof HeronBusinessException business && "publish_busy".equals(business.getCode())) {
                log.info("图文自动槽位等待账号租约 runId={} account={}", run.getId(), run.getAccount());
                return;
            }
            String code = e instanceof HeronBusinessException business ? business.getCode() : "article_auto_failure";
            String reason = e instanceof HeronBusinessException ? e.getMessage() : e.getClass().getSimpleName();
            boolean mayHaveSubmitted = "submitting".equals(run.getStatus());
            finish(run, mayHaveSubmitted ? "unknown" : "failed", mayHaveSubmitted ? "toutiao-browser" : null, null, code, reason);
            log.warn("图文槽位中止 runId={} stage={} code={}", run.getId(), mayHaveSubmitted ? "receipt" : "before_submit", code);
        }
    }

    /** 从 Topic 冻结 Decision 启动共享 Run，并把预约与执行 ID 写回自动槽位。 */
    private void dispatchTopic(HeronArticleAutoRun run) {
        var dispatch = topicConsumer.dispatch(run.getAccount(), policy.getOwnerId(), policy.imageProviderChain(), policy.getSources());
        if (dispatch == null) {
            finish(run, "skipped", null, null, "article_auto_topic_empty",
                "Topic 闸：当前账号没有可恢复 HTTPS 正文和来源选择器的 ELIGIBLE 决策");
            return;
        }
        var row = resultRow("topic_queued", "topic", null, null, null, null);
        row.setExecutionRunId(dispatch.runId());
        row.setTopicReservationId(dispatch.reservationId());
        row.setSourceId(dispatch.sourceId());
        row.setEvidenceUrl(dispatch.url());
        try {
            row.setEvidenceHost(URI.create(dispatch.url()).getHost());
        } catch (IllegalArgumentException ignored) {
            row.setEvidenceHost(null);
        }
        move(run, row);
        run.setExecutionRunId(dispatch.runId());
        run.setTopicReservationId(dispatch.reservationId());
        run.setSourceId(dispatch.sourceId());
        run.setEvidenceUrl(dispatch.url());
        log.info("图文自动槽位已转 Topic 共享 Run runId={} executionRunId={} projectId={}",
            run.getId(), dispatch.runId(), dispatch.projectId());
    }

    /**
     * SHADOW：用 LEGACY 刚取到的同一 URL/HTML 哈希、同一选择器、同一编辑标题启动 对照，
     * 不改变本槽位产出与发布路径。任一冻结输入对不上就跳过并记账，不制造“伪严格”样本。
     */
    private void dispatchShadow(HeronArticleAutoRun run, Hit hit, String sourceUrl, String sourceSha256) {
        if (topicConsumer == null || !topicConsumer.shadowEnabled(run.getAccount())) return;
        String selector = policy.getSources() == null ? null : policy.getSources().get(hit.sourceId());
        var expectation = new TopicArticleConsumer.ShadowExpectation(run.getAccount(), sourceUrl, sourceSha256,
            selector, hit.candidate().getTitle(), policy.imageProviderChain(),
            TopicArticleConsumer.DEFAULT_FORMAT_PROFILE, hit.sourceId());
        try {
            var dispatch = topicConsumer.dispatchShadow(expectation, policy.getOwnerId(), policy.getSources());
            if (dispatch == null) {
                var skip = JSON.createObjectNode()
                    .put("status", "skipped")
                    .put("reason", "no_same_source_decision")
                    .put("legacyEvidenceUrl", sourceUrl)
                    .put("legacyEvidenceSha256", sourceSha256)
                    .put("legacyEditorialTitle", expectation.editorialTitle())
                    .put("skippedAt", now().toString());
                var patch = new HeronArticleAutoRun();
                patch.setShadowReportJson(skip.toString());
                patch.setUpdateBy(policy.getOwnerId());
                move(run, patch);
                run.setShadowReportJson(skip.toString());
                log.info("SHADOW 没有同源同选择器 Topic 决策 account={} sourceUrl={}", run.getAccount(), sourceUrl);
                return;
            }
            var patch = new HeronArticleAutoRun();
            patch.setShadowExecutionRunId(dispatch.runId());
            ObjectNode seed = JSON.createObjectNode()
                .put("status", "launched")
                .put("matchStatus", dispatch.matchStatus())
                .put("sameSourceUrl", true)
                .put("legacyEvidenceUrl", sourceUrl)
                .put("legacyEvidenceSha256", sourceSha256)
                .put("legacySelectorSha256", selector == null ? "" : sha256(selector))
                .put("shadowSourceId", dispatch.sourceId() == null ? 0L : dispatch.sourceId())
                .put("legacyEditorialTitle", expectation.editorialTitle())
                .put("articleEditorialTitle", dispatch.title())
                .put("formatProfile", expectation.formatProfile())
                .put("imageProvider", expectation.imageProvider())
                // 模型与提示词版本分别记录，不参与同输入判定；两边升级节奏本来就不同。
                .put("legacyModel", ArticleAutoContent.MODEL)
                .put("legacyPromptVersion", ArticleAutoContent.draftPromptVersion())
                .put("articleModel", ArticleAutoContent.MODEL)
                .put("articlePlanPromptVersion", ArticleAutoContent.planPromptVersion())
                .put("articleDraftPromptVersion", ArticleAutoContent.draftPromptVersion())
                .put("shadowDecisionId", dispatch.decisionId())
                .put("shadowSnapshotItemId", dispatch.snapshotItemId() == null ? 0L : dispatch.snapshotItemId())
                .put("shadowProjectId", dispatch.projectId())
                .put("shadowRunId", dispatch.runId())
                .put("launchedAt", now().toString());
            var mismatches = seed.putArray("mismatches");
            dispatch.mismatches().forEach(mismatches::add);
            patch.setShadowReportJson(seed.toString());
            patch.setUpdateBy(policy.getOwnerId());
            move(run, patch);
            run.setShadowExecutionRunId(dispatch.runId());
            run.setShadowReportJson(seed.toString());
            log.info("图文 SHADOW 已同源同输入启动 runId={} shadowRunId={} decisionId={} matchStatus={} sourceSha256={}",
                run.getId(), dispatch.runId(), dispatch.decisionId(), dispatch.matchStatus(), sourceSha256);
        } catch (RuntimeException e) {
            // SHADOW 是旁路观测，任何失败都不能影响正式 LEGACY 生产。
            log.warn("图文 SHADOW 启动失败，继续 LEGACY runId={} reason={}", run.getId(), e.toString());
        }
    }

    private static String sha256(String value) {
        return DigestUtil.sha256Hex(value);
    }

    /**
     * 延迟对比：正式槽位已冻结、影子 Run 已成功时生成观测报告。
     *
     * <p>不比较“谁更适合发布”，只暴露标题、正文长度和审核状态的差异；对比结果不参与任何门禁。
     */
    private void refreshShadowReports(String account) {
        if (topicConsumer == null) return;
        var pending = runs.selectList(QueryBuilder.lambda(HeronArticleAutoRun.class)
            .eq(HeronArticleAutoRun::getAccount, account)
            .isNotNull(HeronArticleAutoRun::getShadowExecutionRunId)
            .like(HeronArticleAutoRun::getShadowReportJson, "%\"status\":\"launched\"%")
            .isNotNull(HeronArticleAutoRun::getVersionId)
            .orderByDesc(HeronArticleAutoRun::getId).last("LIMIT 5").build());
        for (HeronArticleAutoRun run : pending) {
            try {
                compareShadow(run);
            } catch (RuntimeException e) {
                log.warn("SHADOW 对比失败 runId={} reason={}", run.getId(), e.toString());
            }
        }
    }

    private void compareShadow(HeronArticleAutoRun run) {
        var shadow = topicConsumer.state(run.getShadowExecutionRunId());
        ObjectNode report = shadowReport(run);
        if (report == null || !"launched".equals(report.path("status").asString(""))) return;
        if ("failed".equals(shadow.status()) || "cancelled".equals(shadow.status())) {
            report.put("status", "failed").put("shadowStatus", shadow.status())
                .put("shadowFailureCode", shadow.failureCode()).put("completedAt", now().toString());
            patchShadowReport(run, report);
            return;
        }
        if (!"succeeded".equals(shadow.status()) || shadow.content() == null || shadow.versionId() == null) {
            return;
        }
        var legacy = versions.selectById(run.getVersionId());
        if (legacy == null) return;
        JsonNode legacyArticle = JSON.readTree(legacy.getContentSnapshot());
        JsonNode shadowArticle = JSON.readTree(shadow.content());
        String legacyTitle = legacyArticle.path("title").asString("");
        String shadowTitle = shadowArticle.path("title").asString("");
        var shadowVersion = versions.selectById(shadow.versionId());
        report.put("status", "completed");
        report.put("legacyVersionId", legacy.getId()).put("shadowVersionId", shadow.versionId());
        report.put("legacyContentSha256", legacy.getContentSha256()).put("shadowContentSha256", shadow.contentSha256());
        report.put("legacyTitle", legacyTitle).put("shadowTitle", shadowTitle);
        report.put("titleSimilarity", similarity(legacyTitle, shadowTitle));
        report.put("legacyBodyChars", bodyChars(legacyArticle)).put("shadowBodyChars", bodyChars(shadowArticle));
        report.put("legacyReviewStatus", legacy.getReviewStatus());
        report.put("shadowReviewStatus", shadowVersion == null ? null : shadowVersion.getReviewStatus());
        report.put("sourceSha256Enforced", true);
        // 只有冻结输入全部一致时才把它当严格对照；PARTIALLY_MATCHED 只能作方向性观察。
        report.put("strictComparison", "FULL".equals(report.path("matchStatus").asString("")));
        report.put("comparisonScope", "same_source_same_selector_same_title");
        report.put("completedAt", now().toString());
        patchShadowReport(run, report);
        log.info("SHADOW 同源对比完成 runId={} legacyVersion={} shadowVersion={} titleSimilarity={}",
            run.getId(), legacy.getId(), shadow.versionId(), report.path("titleSimilarity").asDouble());
    }

    private ObjectNode shadowReport(HeronArticleAutoRun run) {
        String json = run.getShadowReportJson();
        if (json == null || json.isBlank()) return null;
        try {
            JsonNode node = JSON.readTree(json);
            return node instanceof ObjectNode object ? object : null;
        } catch (RuntimeException e) {
            log.warn("SHADOW 报告不可解析 runId={}", run.getId());
            return null;
        }
    }

    private void patchShadowReport(HeronArticleAutoRun run, ObjectNode report) {
        var patch = new HeronArticleAutoRun();
        patch.setShadowReportJson(report.toString());
        patch.setUpdateBy(policy.getOwnerId());
        move(run, patch);
        run.setShadowReportJson(report.toString());
    }

    private static int bodyChars(JsonNode article) {
        int total = 0;
        for (JsonNode paragraph : article.path("paragraphs")) {
            total += paragraph.path("text").asString("").length();
        }
        return total;
    }

    /** 标题字符二元组 Jaccard；只用于观测相似度，不用于任何发布判断。 */
    private static double similarity(String left, String right) {
        var a = bigrams(left);
        var b = bigrams(right);
        if (a.isEmpty() && b.isEmpty()) return 1.0;
        if (a.isEmpty() || b.isEmpty()) return 0.0;
        var intersection = new java.util.HashSet<>(a);
        intersection.retainAll(b);
        var union = new java.util.HashSet<>(a);
        union.addAll(b);
        return union.isEmpty() ? 0.0 : (double) intersection.size() / union.size();
    }

    private static java.util.Set<String> bigrams(String value) {
        var grams = new java.util.HashSet<String>();
        if (value == null) return grams;
        String text = value.replaceAll("\\s+", "");
        for (int i = 0; i + 1 < text.length(); i++) grams.add(text.substring(i, i + 2));
        return grams;
    }

    /**
     * 自动线只产稿入队：沙箱和灰度闸仍在，但真实发送交给 PublishDispatcher。
     * 入队后槽位保持 ready，账号占用由 publish_attempt_id 维持，不再在 tick 内打开浏览器。
     */
    private void enqueue(HeronArticleAutoRun run, String articleJson, long sourceId) {
        byte[] archive = run.getArchive();
        var simulated = sandbox.run(sandboxAttempt(run), archive);
        long approved = reviewedTrials(run.getAccount(), sourceId);
        if (!liveAllowed(policy, sourceId, approved)) {
            var row = resultRow("sandbox_completed", "sandbox", null, JSON.writeValueAsString(simulated), null, null);
            move(run, row);
            log.info("图文仅进沙箱 runId={} sourceId={} priorSandbox={}", run.getId(), sourceId, approved);
            return;
        }
        publishAdmission.requireEligible(run.getVersionId(), run.getContentSha256(),
            ArticlePublishAdmissionService.Channel.AUTOMATIC);
        publisher.requireProfile(run.getAccount());
        var attempt = publishService.prepareAuto(run, policy.getOwnerId());
        var row = new HeronArticleAutoRun();
        row.setStatus("ready");
        row.setPublishAttemptId(attempt.getId());
        row.setPublishSource("toutiao-outbox");
        move(run, row);
        run.setPublishAttemptId(attempt.getId());
        log.info("图文自动槽位已入队 runId={} attemptId={} nextAttemptAt={}",
            run.getId(), attempt.getId(), attempt.getNextAttemptAt());
    }

    /** 给审核员下载本次冻结的实际包，不重新抓取或组装。 */
    public byte[] downloadBundle(long id, long actor, boolean admin) {
        var run = requireVisibleRun(id, actor, admin);
        byte[] archive = run.getArchive();
        if (archive == null || !DigestUtil.sha256Hex(archive).equals(run.getBundleSha256())) {
            throw rejected("article_auto_bundle_unavailable", "本次槽位尚没有可核验的冻结包");
        }
        return archive;
    }

    /** 核对后台确认未发表后释放账号；候选和槽位继续保留，不允许同稿重发。 */
    public void resolveAsNotPublished(long id, long actor, boolean admin, String bundleSha, boolean confirmed, String reason) {
        var run = requireVisibleRun(id, actor, admin);
        if (!UNSETTLED.contains(run.getStatus()) || !confirmed || !Objects.equals(run.getBundleSha256(), bundleSha)
            || reason == null || reason.isBlank() || reason.length() > 1000 || reason.indexOf('\0') >= 0
            || run.getUpdateTime().plusMinutes(5).isAfter(now())) {
            throw rejected("article_auto_resolution_blocked", "需要在后台核对未发表，并确认进程已结束、包指纹一致，再填写理由");
        }
        var row = resultRow("not_published", "toutiao-browser", null, null, "article_auto_operator_resolved", reason.strip());
        row.setUpdateBy(actor);
        move(run, row);
        log.info("图文外部提交人工核对为未发表 runId={} actor={}", id, actor);
    }

    /** 槽位页只返回审计元数据，无 ZIP 和源正文。 */
    public PageResult<org.dromara.heron.domain.vo.ArticleAutoRunVo> history(long actor, boolean admin, PageQuery pageQuery) {
        var query = QueryBuilder.lambda(HeronArticleAutoRun.class).eq(!admin, HeronArticleAutoRun::getCreateBy, actor)
            .orderByDesc(HeronArticleAutoRun::getSlotTime).build();
        query.select(HeronArticleAutoRun.class, field -> !"archive".equals(field.getProperty()) && !"reviewQuote".equals(field.getProperty()));
        var page = runs.selectVoPage(pageQuery.build(), query);
        return PageResult.build(page.getRecords(), page.getTotal());
    }

    private HeronArticleAutoRun requireVisibleRun(long id, long actor, boolean admin) {
        var run = runs.selectById(id);
        if (run == null || !admin && !Objects.equals(run.getCreateBy(), actor)) throw new HeronAccessException();
        return run;
    }

    private long reviewedTrials(String account, long sourceId) {
        var query = QueryBuilder.lambda(HeronArticleAutoRun.class).eq(HeronArticleAutoRun::getAccount, account)
            .eq(HeronArticleAutoRun::getSourceId, sourceId).eq(HeronArticleAutoRun::getStatus, "sandbox_completed")
            .orderByDesc(HeronArticleAutoRun::getId).last("LIMIT 30").build();
        query.select(HeronArticleAutoRun::getVersionId);
        var ids = runs.selectList(query).stream().map(HeronArticleAutoRun::getVersionId).filter(Objects::nonNull).distinct().toList();
        return ids.size() < GRAY_COUNT ? 0 : versions.selectCount(QueryBuilder.lambda(HeronArticleVersion.class)
            .in(HeronArticleVersion::getId, ids).eq(HeronArticleVersion::getReviewStatus, "sandbox_approved").build());
    }

    static boolean liveAllowed(ArticleAutoProperties rules, long sourceId, long sandboxCount) {
        return rules.isLiveEnabled() && rules.getLiveSources().contains(sourceId) && sandboxCount >= GRAY_COUNT;
    }

    private Hit choose(LocalDateTime slot) {
        var previousQuery = QueryBuilder.lambda(HeronArticleAutoRun.class).isNotNull(HeronArticleAutoRun::getEvidenceHost)
            .orderByDesc(HeronArticleAutoRun::getId).last("LIMIT 1").build();
        previousQuery.select(HeronArticleAutoRun::getEvidenceHost);
        var previous = runs.selectOne(previousQuery);
        String blockedHost = previous == null ? null : previous.getEvidenceHost();
        var ranked = candidates.selectList(QueryBuilder.lambda(HeronNewsCandidate.class).ge(HeronNewsCandidate::getLastSeenAt, slot.minusHours(24))
            .isNull(HeronNewsCandidate::getClaimedBy).isNull(HeronNewsCandidate::getActiveTaskId).isNull(HeronNewsCandidate::getPublishedAt)
            .isNull(HeronNewsCandidate::getSourceKind).orderByDesc(HeronNewsCandidate::getHeatScore)
            .orderByAsc(HeronNewsCandidate::getBestRank).orderByDesc(HeronNewsCandidate::getId).last("LIMIT 80").build());
        for (var candidate : ranked) {
            if (works.findByCandidateId(candidate.getId()) != null || runs.selectCount(QueryBuilder.lambda(HeronArticleAutoRun.class)
                .eq(HeronArticleAutoRun::getCandidateId, candidate.getId()).build()) > 0) continue;
            var items = JSON.readTree(candidate.getEvidence()).path("items");
            if (!items.isArray()) continue;
            for (var item : items) {
                if (!item.path("manual").isBoolean() || item.path("manual").asBoolean()
                    || !item.path("topicOnly").isBoolean() || item.path("topicOnly").asBoolean()) continue;
                long sourceId = item.path("sourceId").asLong(0);
                String selector = policy.getSources().get(sourceId);
                if (selector == null || selector.isBlank() || selector.length() > 200 || !enabledSource(sources.selectById(sourceId))) continue;
                URI uri;
                try { uri = URI.create(item.path("sourceUrl").asString("")); } catch (IllegalArgumentException e) { continue; }
                if ("https".equals(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null
                    && !sameDomain(uri.getHost(), blockedHost)) return new Hit(candidate, sourceId, uri, selector);
            }
        }
        return null;
    }

    private static boolean sameDomain(String left, String right) {
        if (right == null) return false;
        String a = left.toLowerCase(java.util.Locale.ROOT), b = right.toLowerCase(java.util.Locale.ROOT);
        return a.equals(b) || a.endsWith("." + b) || b.endsWith("." + a)
            || a.replaceFirst("^www\\.", "").equals(b.replaceFirst("^www\\.", ""));
    }

    private void registerHit(HeronArticleAutoRun run, Hit hit) {
        var update = new HeronArticleAutoRun();
        update.setCandidateId(hit.candidate().getId());
        update.setSourceId(hit.sourceId());
        update.setEvidenceUrl(hit.url().toString());
        update.setEvidenceHost(hit.url().getHost());
        move(run, update);
        run.setCandidateId(hit.candidate().getId());
        run.setSourceId(hit.sourceId());
        run.setEvidenceUrl(hit.url().toString());
        run.setEvidenceHost(hit.url().getHost());
    }

    private void freeze(HeronArticleAutoRun run, Hit hit, NewsArticleBody evidence, ArticleAutoContent.Result draft, byte[] bytes) {
        String snapshot = draft.article().toString();
        long workId = IdUtil.getSnowflakeNextId(), versionId = IdUtil.getSnowflakeNextId();
        String bodySha = DigestUtil.sha256Hex(snapshot), bundleSha = DigestUtil.sha256Hex(bytes);
        tx.executeWithoutResult(t -> {
            var work = new HeronArticleWork();
            work.setId(workId);
            work.setOwnerId(policy.getOwnerId());
            work.setCandidateId(hit.candidate().getId());
            work.setCandidateTitle(hit.candidate().getTitle());
            work.setEvidenceSnapshot(hit.candidate().getEvidence());
            work.setLatestVersionId(versionId);
            audit(work);
            insert(works.insert(work));
            var version = new HeronArticleVersion();
            version.setId(versionId);
            version.setWorkId(workId);
            version.setVersionNo(1);
            version.setContentSnapshot(snapshot);
            version.setContentSha256(bodySha);
            version.setAuthorIdentity(draft.authorIdentity());
            // 此字段是人工审稿；模型核查的依据独立写自动槽位，不能冒充人工批准。
            version.setReviewStatus("pending");
            audit(version);
            insert(versions.insert(version));
            if (draft.claim() != null && claimAudits != null) {
                claimAudits.record(workId, versionId, policy.getOwnerId(), draft.claim());
            }
            if (draft.claim() != null && claimProjection != null) {
                // 自动槽位与手工工作台共用一套 Claim 账本：项目、Run、阶段、证据、视觉和审稿同时可用。
                claimProjection.project(workId, versionId, policy.getAccount(), hit.candidate().getTitle(),
                    draft.claim().document(), draft.qualityReport().path("brief"), draft.claim(),
                    draft.qualityReport().path("scores").path("pass").asBoolean(true), policy.getOwnerId());
            }
            var row = resultRow("ready", null, null, null, null, null);
            row.setWorkId(workId);
            row.setVersionId(versionId);
            row.setEvidenceUrl(evidence.url());
            row.setEvidenceSha256(evidence.htmlSha256());
            row.setReviewQuote(draft.reviewQuote());
            row.setArchive(bytes);
            row.setContentSha256(bodySha);
            row.setBundleSha256(bundleSha);
            update(run, row);
        });
        run.setStatus("ready");
        run.setWorkId(workId);
        run.setVersionId(versionId);
        run.setEvidenceUrl(evidence.url());
        run.setContentSha256(bodySha);
        run.setBundleSha256(bundleSha);
        run.setArchive(bytes);
    }

    private void releaseStalePreparation(String account) {
        var patch = resultRow("failed", null, null, null, "article_auto_preparation_expired", "生产中断，未进入外部提交；不补发该槽位");
        patch.setUpdateTime(now());
        tx.executeWithoutResult(t -> runs.update(patch, QueryBuilder.lambda(HeronArticleAutoRun.class)
            .eq(HeronArticleAutoRun::getAccount, account).in(HeronArticleAutoRun::getStatus, Set.of("producing", "ready"))
            .isNull(HeronArticleAutoRun::getPublishAttemptId)
            .lt(HeronArticleAutoRun::getUpdateTime, now().minusMinutes(20)).build()));
    }

    private void reconcile(HeronArticleAutoRun run) {
        if (run.getPublishAttemptId() != null) {
            try {
                dispatcher.reconcile(run.getPublishAttemptId(), policy.getOwnerId());
            } catch (HeronBusinessException e) {
                log.info("图文自动对账跳过 runId={} attemptId={} code={}",
                    run.getId(), run.getPublishAttemptId(), e.getCode());
            }
            return;
        }
        if (run.getExecutionRunId() != null
            && ("topic_queued".equals(run.getStatus()) || "topic_running".equals(run.getStatus()))) {
            reconcileTopic(run);
            return;
        }
        // 对账不受 auto live 开关限制：关 live 止损后仍要能把 UNKNOWN 查成 published/not_published。
        if (run.getUpdateTime().plusMinutes(5).isAfter(now())) return;
        String token = lease.tryAcquire(run.getAccount());
        if (token == null) {
            log.info("图文自动对账等待账号租约 runId={} account={}", run.getId(), run.getAccount());
            return;
        }
        try {
            var version = versions.selectById(run.getVersionId());
            if (version == null || !Objects.equals(run.getWorkId(), version.getWorkId())) return;
            var result = publisher.submitBundle(run, version.getContentSnapshot(), true);
            if ("published".equals(result.status()) || "submitted".equals(result.status())) {
                move(run, resultRow(result.status(), "toutiao-browser", result.url(), result.receiptJson(), null, null));
            } else log.info("头条待核对，账号保持锁定 runId={} code={}", run.getId(), result.code());
        } catch (RuntimeException e) {
            log.warn("头条回执核对未完成 runId={} error={}", run.getId(), e.getClass().getSimpleName());
        } finally {
            lease.release(run.getAccount(), token);
        }
    }

    /**
     * 共享 Run 成功后把“已冻结版本 + RENDER 包”回填到自动槽位，再走同一套沙箱/发布闸。
     * 失败只记录稳定错误码，不复制 Run 内部的阶段细节，避免双份事实。
     */
    private void reconcileTopic(HeronArticleAutoRun run) {
        try {
            var state = topicConsumer.state(run.getExecutionRunId());
            if (state == null) {
                finish(run, "failed", "topic", null, "article_auto_topic_state_missing", "Topic Run 状态不可读");
                return;
            }
            if (state.failureCode() != null || "failed".equals(state.status()) || "cancelled".equals(state.status())
                || "missing".equals(state.status())) {
                finish(run, "failed", "topic", null,
                    state.failureCode() == null ? "article_auto_topic_failed" : state.failureCode(),
                    "Topic 共享 Run 未成功，自动槽位不生成第二份内容");
                return;
            }
            if (!"succeeded".equals(state.status())) {
                if ("topic_queued".equals(run.getStatus())) {
                    move(run, resultRow("topic_running", "topic", null, null, null, null));
                    log.info("图文自动槽位进入 Topic 共享 Run 执行中 runId={} executionRunId={}",
                        run.getId(), run.getExecutionRunId());
                }
                return;
            }
            if (state.versionId() == null || state.content() == null || state.archive() == null) {
                finish(run, "failed", "topic", null, "article_auto_topic_artifact_missing",
                    "Topic Run 已成功但冻结版本或 RENDER 包缺失");
                return;
            }
            var row = resultRow("ready", "topic", null, null, null, null);
            row.setWorkId(state.workId());
            row.setVersionId(state.versionId());
            row.setContentSha256(state.contentSha256());
            row.setBundleSha256(state.bundleSha256());
            row.setArchive(state.archive());
            move(run, row);
            run.setWorkId(state.workId());
            run.setVersionId(state.versionId());
            run.setContentSha256(state.contentSha256());
            run.setBundleSha256(state.bundleSha256());
            run.setArchive(state.archive());
            if (run.getSourceId() == null) {
                finish(run, "failed", "topic", null, "article_auto_topic_source_missing", "Topic 决策缺少来源编号");
                return;
            }
            enqueue(run, state.content(), run.getSourceId());
        } catch (RuntimeException e) {
            log.warn("Topic 自动槽位回填失败 runId={} executionRunId={} error={}",
                run.getId(), run.getExecutionRunId(), e.getClass().getSimpleName());
        }
    }

    private static HeronArticleSandboxAttempt sandboxAttempt(HeronArticleAutoRun run) {
        var attempt = new HeronArticleSandboxAttempt();
        attempt.setId(run.getId());
        attempt.setVersionId(run.getVersionId());
        attempt.setAccount(run.getAccount());
        attempt.setBundleSha256(run.getBundleSha256());
        attempt.setContentSha256(run.getContentSha256());
        return attempt;
    }

    private static boolean enabledSource(HeronNewsSource source) {
        return source != null && "0".equals(source.getEnabled()) && "0".equals(source.getAuto());
    }

    private void finish(HeronArticleAutoRun run, String state, String source, String receipt, String code, String reason) {
        move(run, resultRow(state, source, null, receipt, code, reason));
    }

    private void move(HeronArticleAutoRun run, HeronArticleAutoRun patch) {
        tx.executeWithoutResult(t -> update(run, patch));
        if (patch.getStatus() != null) run.setStatus(patch.getStatus());
    }

    private void update(HeronArticleAutoRun run, HeronArticleAutoRun patch) {
        patch.setUpdateTime(now());
        if (patch.getUpdateBy() == null) patch.setUpdateBy(policy.getOwnerId());
        insert(runs.update(patch, QueryBuilder.lambda(HeronArticleAutoRun.class).eq(HeronArticleAutoRun::getId, run.getId())
            .eq(HeronArticleAutoRun::getStatus, run.getStatus()).build()));
    }

    private static HeronArticleAutoRun resultRow(String state, String source, String url, String receipt, String code, String reason) {
        var row = new HeronArticleAutoRun();
        row.setStatus(state);
        row.setPublishSource(source);
        row.setPlatformUrl(url);
        row.setReceiptJson(receipt);
        row.setFailureCode(code);
        if (reason != null) row.setFailureReason(reason.substring(0, Math.min(1000, reason.length())));
        return row;
    }

    private void audit(org.dromara.common.mybatis.core.domain.BaseEntity row) {
        row.setCreateBy(policy.getOwnerId());
        row.setUpdateBy(policy.getOwnerId());
        row.setCreateTime(now());
        row.setUpdateTime(row.getCreateTime());
    }

    private static void insert(int affected) {
        if (affected != 1) throw rejected("article_auto_state_conflict", "自动槽位状态写入失败，请先核对账本");
    }

    private static LocalDateTime now() { return LocalDateTime.now(ZoneOffset.UTC); }
    private static HeronBusinessException rejected(String code, String reason) { return new HeronBusinessException(409, code, reason); }
    private record Hit(HeronNewsCandidate candidate, long sourceId, URI url, String selector) { }
}
