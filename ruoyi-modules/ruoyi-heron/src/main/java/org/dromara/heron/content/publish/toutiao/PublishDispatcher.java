package org.dromara.heron.content.publish.toutiao;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.ArticleAutoProperties;
import org.dromara.heron.config.properties.ArticlePublishProperties;
import org.dromara.heron.content.article.application.ArticleArtifactService;
import org.dromara.heron.content.article.application.ArticlePublishAdmissionService;
import org.dromara.heron.content.article.v2.ArticleDocument;
import org.dromara.heron.content.publish.PublishLeaseService;
import org.dromara.heron.content.publish.account.PublishAccountService;
import org.dromara.heron.content.publish.account.PublishApprovalService;
import org.dromara.heron.content.publish.account.PublishSessionService;
import org.dromara.heron.domain.HeronArticleAutoRun;
import org.dromara.heron.domain.HeronArticlePublication;
import org.dromara.heron.domain.HeronArticlePublishAttempt;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronPublishSession;
import org.dromara.heron.persistence.mapper.HeronArticleAutoRunMapper;
import org.dromara.heron.persistence.mapper.HeronArticlePublicationMapper;
import org.dromara.heron.persistence.mapper.HeronArticlePublishAttemptMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 发布 outbox 的唯一发送器。
 *
 * <p>手动和自动都只写 {@code heron_article_publish_attempt}，由本类统一做账号闸、审批闸、登录态闸、
 * 租约、CAS 和退避。自动槽位不再在 tick 内直接打开浏览器。
 *
 * <p>防封号是硬约束：每次最多发一条；账号级最小间隔和 24 小时配额在启动浏览器之前检查；
 * 点击前失败才允许有限退避，点击后 UNKNOWN 永不自动重试；need_reauth 直接冷却账号。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PublishDispatcher {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> RETRYABLE = Set.of("PREPARED", "FAILED");
    private static final Set<String> TERMINAL_CODES = Set.of(
        "publish_stopped", "publish_account_not_active", "publish_account_live_disabled",
        "publish_account_revoked", "publish_approval_missing", "publish_session_invalid",
        "publish_session_generation", "publish_session_stale", "publish_daily_quota", "publish_min_interval");

    private final HeronArticlePublishAttemptMapper attempts;
    private final HeronArticlePublicationMapper publications;
    private final HeronArticleVersionMapper versions;
    private final HeronArticleAutoRunMapper autoRuns;
    private final ArticlePublishAdmissionService admission;
    private final ArticleArtifactService artifacts;
    private final ToutiaoPublisher publisher;
    private final PublishLeaseService lease;
    private final PublishAccountService accounts;
    private final PublishApprovalService approvals;
    private final PublishSessionService sessions;
    private final ArticlePublishProperties policy;
    private final ArticleAutoProperties autoPolicy;

    /** 手动提交入口；与自动 dispatcher 共用同一条发送路径。 */
    public HeronArticlePublishAttempt dispatch(long attemptId, long actor) {
        if (!policy.isEnabled()) {
            throw new HeronBusinessException(503, "publish_disabled", "发布总开关未开启");
        }
        HeronArticlePublishAttempt attempt = requireAttempt(attemptId);
        if (!canDispatch(attempt)) {
            throw new HeronBusinessException(409, "article_publish_state",
                "当前 attempt 不可发送：" + attempt.getStatus());
        }
        Context context = context(attempt, true);
        accounts.requirePublishReady(attempt.getAccountAlias());
        approvals.requirePublishApproved(attempt.getAccountAlias());
        requireSession(attempt);
        String token = lease.tryAcquire(attempt.getAccountAlias());
        if (token == null) throw publishBusy(attempt.getAccountAlias());
        int attemptNo = (attempt.getAttempts() == null ? 0 : attempt.getAttempts()) + 1;
        try {
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            int changed = attempts.update(null, Wrappers.lambdaUpdate(HeronArticlePublishAttempt.class)
                .eq(HeronArticlePublishAttempt::getId, attemptId)
                .in(HeronArticlePublishAttempt::getStatus, RETRYABLE)
                .set(HeronArticlePublishAttempt::getStatus, "SUBMITTING")
                .set(HeronArticlePublishAttempt::getSubmittedAt, now)
                .set(HeronArticlePublishAttempt::getNextAttemptAt, null)
                .set(HeronArticlePublishAttempt::getErrorCode, null)
                .set(HeronArticlePublishAttempt::getUpdateBy, actor)
                .set(HeronArticlePublishAttempt::getUpdateTime, now)
                .setSql("attempts = attempts + 1"));
            if (changed != 1) {
                throw new HeronBusinessException(409, "article_publish_race", "发布尝试已被其他请求提交");
            }
            try {
                ToutiaoPublisher.Result result = context.channel() == ArticlePublishAdmissionService.Channel.AUTOMATIC
                    ? publisher.submitBundle(context.autoRun(), context.version().getContentSnapshot(), false)
                    : publisher.submitDocument(attemptId, attempt.getAccountAlias(), attempt.getTitle(),
                        attempt.getPayloadHash(), context.document(), false);
                return settle(context, result, actor, attemptNo);
            } catch (HeronBusinessException e) {
                if (e.getStatus() == 503) {
                    return markUnknown(attemptId, null, actor);
                }
                settleFailure(context, e.getCode(), actor, attemptNo, null);
                throw e;
            } catch (RuntimeException e) {
                log.warn("发布回执不可确认 attemptId={} reason={}", attemptId, e.getClass().getSimpleName());
                return markUnknown(attemptId, null, actor);
            }
        } finally {
            lease.release(attempt.getAccountAlias(), token);
        }
    }

    /** 调度器只处理已到期的 outbox；每拍最多一条，账号闸不满足就跳过，不产生浏览器调用。 */
    public void dispatchPending() {
        if (!policy.isEnabled()) return;
        String token = lease.tryAcquireDispatch();
        if (token == null) return;
        try {
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            List<HeronArticlePublishAttempt> due = attempts.selectList(QueryBuilder.lambda(HeronArticlePublishAttempt.class)
                .eq(HeronArticlePublishAttempt::getChannel, "AUTO")
                .eq(HeronArticlePublishAttempt::getStatus, "PREPARED")
                .and(w -> w.isNull(HeronArticlePublishAttempt::getNextAttemptAt)
                    .or().le(HeronArticlePublishAttempt::getNextAttemptAt, now))
                .orderByAsc(HeronArticlePublishAttempt::getNextAttemptAt)
                .last("LIMIT " + Math.max(1, policy.getDispatchBatchSize())).build());
            for (HeronArticlePublishAttempt attempt : due) {
                try {
                    dispatch(attempt.getId(), 0L);
                } catch (HeronBusinessException e) {
                    // 配额、间隔、冷却、审批、登录态都是预期内的跳过，不重试、不打开浏览器。
                    log.info("发布 outbox 跳过 attemptId={} code={}", attempt.getId(), e.getCode());
                } catch (RuntimeException e) {
                    log.warn("发布 outbox 失败 attemptId={} reason={}", attempt.getId(), e.getClass().getSimpleName());
                }
            }
        } finally {
            lease.releaseDispatch(token);
        }
    }

    /** 对账只读：不检查 live/审批，避免关 live 止损后 UNKNOWN 永远锁死。 */
    public HeronArticlePublishAttempt reconcile(long attemptId, long actor) {
        if (!policy.isReconcileEnabled()) {
            throw new HeronBusinessException(503, "article_reconcile_disabled", "发布对账未开启");
        }
        HeronArticlePublishAttempt attempt = requireAttempt(attemptId);
        if (!Set.of("UNKNOWN", "SUBMITTING", "SUBMITTED").contains(attempt.getStatus())) {
            throw new HeronBusinessException(409, "article_publish_state", "只有 UNKNOWN/SUBMITTING/SUBMITTED 可对账");
        }
        Context context = context(attempt, false);
        accounts.requireInspectable(attempt.getAccountAlias());
        String token = lease.tryAcquire(attempt.getAccountAlias());
        if (token == null) throw publishBusy(attempt.getAccountAlias());
        try {
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            int changed = attempts.update(null, Wrappers.lambdaUpdate(HeronArticlePublishAttempt.class)
                .eq(HeronArticlePublishAttempt::getId, attemptId)
                .eq(HeronArticlePublishAttempt::getStatus, attempt.getStatus())
                .set(HeronArticlePublishAttempt::getStatus, "RECONCILING")
                .set(HeronArticlePublishAttempt::getUpdateBy, actor)
                .set(HeronArticlePublishAttempt::getUpdateTime, now));
            if (changed != 1) throw new HeronBusinessException(409, "article_publish_race", "发布尝试已被其他请求对账");
            try {
                ToutiaoPublisher.Result result = context.channel() == ArticlePublishAdmissionService.Channel.AUTOMATIC
                    ? publisher.submitBundle(context.autoRun(), context.version().getContentSnapshot(), true)
                    : publisher.submitDocument(attemptId, attempt.getAccountAlias(), attempt.getTitle(),
                        attempt.getPayloadHash(), context.document(), true);
                if ("published".equals(result.status()) || "submitted".equals(result.status())) {
                    return settle(context, result, actor, attempt.getAttempts());
                }
                if ("need_reauth".equals(result.status())) {
                    accounts.pauseForReauth(attempt.getAccountAlias(), result.code());
                    sessions.markExpired(attempt.getAccountAlias(), result.code());
                }
                return markUnknown(attemptId, result, actor);
            } catch (RuntimeException e) {
                log.warn("图文发布对账未确认 attemptId={} reason={}", attemptId, e.getClass().getSimpleName());
                return markUnknown(attemptId, null, actor);
            }
        } finally {
            lease.release(attempt.getAccountAlias(), token);
        }
    }

    /** 人工 verify；一次只查一个账号，不进入自动 scheduler。 */
    public HeronPublishSession verifySession(String publishAccountId, long actor) {
        accounts.requireInspectable(publishAccountId);
        String token = lease.tryAcquire(publishAccountId);
        if (token == null) throw publishBusy(publishAccountId);
        try {
            ToutiaoPublisher.Result result = publisher.verifySession(publishAccountId);
            if ("verified".equals(result.status())) {
                sessions.markVerified(publishAccountId, null, actor);
            } else {
                sessions.markExpired(publishAccountId, result.code());
                accounts.pauseForReauth(publishAccountId, result.code());
            }
            return sessions.current(publishAccountId);
        } finally {
            lease.release(publishAccountId, token);
        }
    }

    /** 人工 bootstrap 登录；成功后 generation+1，但不会自动打开 live。 */
    public HeronPublishSession bootstrap(String publishAccountId, long actor) {
        accounts.require(publishAccountId);
        String token = lease.tryAcquire(publishAccountId);
        if (token == null) throw publishBusy(publishAccountId);
        try {
            ToutiaoPublisher.Result result = publisher.bootstrapLogin(publishAccountId);
            if ("verified".equals(result.status())) {
                HeronPublishSession session = sessions.bootstrapSucceeded(publishAccountId, null, actor);
                accounts.activate(publishAccountId, false, actor);
                return session;
            }
            sessions.markExpired(publishAccountId, result.code());
            accounts.pauseForReauth(publishAccountId, result.code());
            return sessions.current(publishAccountId);
        } finally {
            lease.release(publishAccountId, token);
        }
    }

    /**
     * 自动 attempt 的 generation 允许在重新 bootstrap 后重绑，避免槽位永久占用；
     * 手动 attempt 仍必须重新 prepare，防止拿旧载荷误发。
     */
    private void requireSession(HeronArticlePublishAttempt attempt) {
        try {
            sessions.requireUsable(attempt.getAccountAlias(), attempt.getSessionGeneration());
        } catch (HeronBusinessException e) {
            if (!"publish_session_generation".equals(e.getCode()) || !"AUTO".equals(attempt.getChannel())) {
                throw e;
            }
            int generation = sessions.generation(attempt.getAccountAlias());
            attempts.update(null, Wrappers.lambdaUpdate(HeronArticlePublishAttempt.class)
                .eq(HeronArticlePublishAttempt::getId, attempt.getId())
                .set(HeronArticlePublishAttempt::getSessionGeneration, generation)
                .set(HeronArticlePublishAttempt::getUpdateTime, LocalDateTime.now(ZoneOffset.UTC)));
            attempt.setSessionGeneration(generation);
            sessions.requireUsable(attempt.getAccountAlias(), generation);
        }
    }

    private Context context(HeronArticlePublishAttempt attempt, boolean requireLive) {
        HeronArticleVersion version = versions.selectById(attempt.getVersionId());
        if (version == null) throw new HeronBusinessException(404, "article_version_not_found", "稿件版本不存在");
        ArticleDocument document = ArticleDocument.fromLegacy(JSON.readTree(version.getContentSnapshot()));
        String channel = attempt.getChannel() == null ? "MANUAL" : attempt.getChannel();
        if ("AUTO".equals(channel)) {
            HeronArticleAutoRun run = autoRuns.selectOne(QueryBuilder.lambda(HeronArticleAutoRun.class)
                .eq(HeronArticleAutoRun::getPublishAttemptId, attempt.getId()).build());
            if (run == null) throw new HeronBusinessException(409, "article_auto_run_missing", "自动槽位缺少发布尝试关联");
            if (!Objects.equals(attempt.getBundleSha256(), run.getBundleSha256())) {
                throw new HeronBusinessException(409, "article_auto_bundle_changed", "自动槽位发布包指纹已变化");
            }
            if (requireLive && (!autoPolicy.isLiveEnabled() || !autoPolicy.getLiveSources().contains(run.getSourceId()))) {
                throw new HeronBusinessException(409, "article_auto_live_disabled", "自动发布 live 未开启或来源不在白名单");
            }
            if (requireLive) {
                admission.requireEligible(version.getId(), version.getContentSha256(),
                    ArticlePublishAdmissionService.Channel.AUTOMATIC);
            }
            ArticlePublishService.verifyAttemptPayload(attempt, document);
            return new Context(attempt, version, document, run, ArticlePublishAdmissionService.Channel.AUTOMATIC);
        }
        if (requireLive && (!policy.isLiveEnabled() || !policy.getAllowedAccounts().contains(attempt.getAccountAlias()))) {
            throw new HeronBusinessException(503, "article_publish_live_disabled", "真实发布开关未开启或账号不在白名单");
        }
        if (requireLive) {
            admission.requireEligible(version.getId(), version.getContentSha256(),
                ArticlePublishAdmissionService.Channel.MANUAL);
        }
        ArticlePublishService.verifyAttemptPayload(attempt, document);
        return new Context(attempt, version, document, null, ArticlePublishAdmissionService.Channel.MANUAL);
    }

    private HeronArticlePublishAttempt settle(Context context, ToutiaoPublisher.Result result, long actor, int attemptNo) {
        HeronArticlePublishAttempt attempt = context.attempt();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        var receipt = artifacts.storeText(attempt.getProjectId(), null, null, attempt.getVersionId(),
            "PUBLISH_RECEIPT", result.receiptJson(), "{\"status\":\"" + result.status() + "\"}", actor);
        HeronArticlePublishAttempt patch = new HeronArticlePublishAttempt();
        patch.setId(attempt.getId());
        patch.setReceiptArtifactId(receipt.getId());
        patch.setUpdateBy(actor);
        patch.setUpdateTime(now);
        switch (result.status()) {
            case "published" -> {
                String externalId = ArticlePublishService.externalId(result.url());
                patch.setStatus("PUBLISHED");
                patch.setExternalId(externalId);
                attempts.updateById(patch);
                createPublication(attempt, externalId, result.url(), now, actor, receipt.getId());
                accounts.markPublishAccepted(attempt.getAccountAlias(), now);
                sessions.markUsed(attempt.getAccountAlias(), attempt.getSessionGeneration());
                autoRun(context, "published", result, null, null);
            }
            case "submitted" -> {
                patch.setStatus("SUBMITTED");
                attempts.updateById(patch);
                accounts.markPublishAccepted(attempt.getAccountAlias(), now);
                sessions.markUsed(attempt.getAccountAlias(), attempt.getSessionGeneration());
                autoRun(context, "submitted", result, null, null);
            }
            case "need_reauth" -> {
                patch.setStatus("FAILED");
                patch.setErrorCode(result.code() == null ? "manual_security_check" : result.code());
                attempts.updateById(patch);
                accounts.pauseForReauth(attempt.getAccountAlias(), patch.getErrorCode());
                sessions.markExpired(attempt.getAccountAlias(), patch.getErrorCode());
                autoRun(context, "need_reauth", result, patch.getErrorCode(), null);
            }
            case "unknown" -> {
                patch.setStatus("UNKNOWN");
                patch.setErrorCode(result.code());
                attempts.updateById(patch);
                autoRun(context, "unknown", result, result.code(), null);
            }
            default -> settleFailure(context, result.code() == null ? "worker_failed" : result.code(),
                actor, attemptNo, receipt.getId());
        }
        return attempts.selectById(attempt.getId());
    }

    private void settleFailure(Context context, String code, long actor, int attemptNo, Long receiptArtifactId) {
        HeronArticlePublishAttempt attempt = context.attempt();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        boolean terminal = code != null && TERMINAL_CODES.contains(code);
        // 手动提交由用户同步决定是否重试；自动 outbox 才允许点击前有限退避。
        boolean retry = "AUTO".equals(attempt.getChannel()) && !terminal
            && attemptNo < Math.max(1, policy.getMaxAttempts());
        HeronArticlePublishAttempt patch = new HeronArticlePublishAttempt();
        patch.setId(attempt.getId());
        patch.setStatus(retry ? "PREPARED" : "FAILED");
        patch.setErrorCode(code);
        patch.setNextAttemptAt(retry ? nextAttempt(now, attemptNo) : null);
        patch.setReceiptArtifactId(receiptArtifactId);
        patch.setUpdateBy(actor);
        patch.setUpdateTime(now);
        attempts.updateById(patch);
        autoRun(context, retry ? "ready" : "failed", null, code,
            retry ? patch.getNextAttemptAt() : null);
    }

    private void autoRun(Context context, String status, ToutiaoPublisher.Result result, String code,
                         LocalDateTime nextAttemptAt) {
        if (context.autoRun() == null) return;
        HeronArticleAutoRun patch = new HeronArticleAutoRun();
        patch.setId(context.autoRun().getId());
        patch.setStatus(status);
        patch.setFailureCode(code);
        patch.setPublishSource("AUTO");
        if (result != null) {
            patch.setReceiptJson(result.receiptJson());
            if (result.url() != null) patch.setPlatformUrl(result.url());
        }
        patch.setUpdateTime(LocalDateTime.now(ZoneOffset.UTC));
        autoRuns.updateById(patch);
    }

    private HeronArticlePublishAttempt markUnknown(long attemptId, ToutiaoPublisher.Result result, long actor) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronArticlePublishAttempt patch = new HeronArticlePublishAttempt();
        patch.setId(attemptId);
        patch.setStatus("UNKNOWN");
        patch.setUpdateBy(actor);
        patch.setUpdateTime(now);
        if (result != null && result.code() != null) patch.setErrorCode(result.code());
        attempts.updateById(patch);
        HeronArticleAutoRun run = autoRuns.selectOne(QueryBuilder.lambda(HeronArticleAutoRun.class)
            .eq(HeronArticleAutoRun::getPublishAttemptId, attemptId).build());
        if (run != null) {
            HeronArticleAutoRun auto = new HeronArticleAutoRun();
            auto.setId(run.getId());
            auto.setStatus("unknown");
            auto.setFailureCode(result == null ? null : result.code());
            auto.setUpdateTime(now);
            autoRuns.updateById(auto);
        }
        return attempts.selectById(attemptId);
    }

    private void createPublication(HeronArticlePublishAttempt attempt, String externalId, String url,
                                   LocalDateTime publishedAt, long actor, Long receiptArtifactId) {
        HeronArticlePublication existing = publications.selectOne(QueryBuilder.lambda(HeronArticlePublication.class)
            .eq(HeronArticlePublication::getAccountId, attempt.getAccountAlias())
            .eq(HeronArticlePublication::getExternalId, externalId).build());
        if (existing != null) return;
        HeronArticlePublication publication = new HeronArticlePublication();
        publication.setId(IdUtil.getSnowflakeNextId());
        publication.setProjectId(attempt.getProjectId());
        publication.setVersionId(attempt.getVersionId());
        publication.setAccountId(attempt.getAccountAlias());
        publication.setExternalId(externalId);
        publication.setUrl(url);
        publication.setPublishedAt(publishedAt);
        publication.setRawReceiptArtifactId(receiptArtifactId);
        publication.setCreateBy(actor);
        publication.setUpdateBy(actor);
        publication.setCreateTime(publishedAt);
        publication.setUpdateTime(publishedAt);
        publications.insert(publication);
    }

    private LocalDateTime nextAttempt(LocalDateTime now, int attemptNo) {
        int exponent = Math.min(Math.max(0, attemptNo - 1), 4);
        long minutes = Math.min(policy.getRetryMaxMinutes(), (long) policy.getRetryBaseMinutes() << exponent);
        int jitter = ThreadLocalRandom.current().nextInt(Math.max(1, policy.getRetryJitterSeconds() + 1));
        return now.plusMinutes(minutes).plusSeconds(jitter);
    }

    private HeronArticlePublishAttempt requireAttempt(long attemptId) {
        HeronArticlePublishAttempt attempt = attempts.selectById(attemptId);
        if (attempt == null) throw new HeronBusinessException(404, "article_publish_not_found", "发布尝试不存在");
        return attempt;
    }

    private static boolean canDispatch(HeronArticlePublishAttempt attempt) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if ("PREPARED".equals(attempt.getStatus())) {
            return attempt.getNextAttemptAt() == null || !attempt.getNextAttemptAt().isAfter(now);
        }
        return "FAILED".equals(attempt.getStatus())
            && (attempt.getNextAttemptAt() == null || !attempt.getNextAttemptAt().isAfter(now));
    }

    private static HeronBusinessException publishBusy(String publishAccount) {
        return new HeronBusinessException(409, "publish_busy",
            "平台发布账号 " + publishAccount + " 已有发布或对账任务在执行");
    }

    private record Context(HeronArticlePublishAttempt attempt, HeronArticleVersion version,
                           ArticleDocument document, HeronArticleAutoRun autoRun,
                           ArticlePublishAdmissionService.Channel channel) {
    }
}
