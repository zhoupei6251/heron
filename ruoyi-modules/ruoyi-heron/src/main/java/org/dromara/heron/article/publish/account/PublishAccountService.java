package org.dromara.heron.article.publish.account;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.ArticlePublishProperties;
import org.dromara.heron.domain.HeronArticlePublishAttempt;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronPublishAccount;
import org.dromara.heron.persistence.mapper.HeronArticlePublishAttemptMapper;
import org.dromara.heron.persistence.mapper.HeronPublishAccountMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

/**
 * 平台发布账号资源与防封号节奏控制。
 *
 * <p>这里不启动浏览器：所有检查都在进程外动作之前完成。日配额、最小间隔、冷却期任一不满足，
 * 直接返回 429/409，让调用方保留 attempt 等待下一次，而不是反复试探平台。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PublishAccountService {

    private static final Set<String> ACCEPTED_STATUSES = Set.of("SUBMITTED", "PUBLISHED", "UNKNOWN", "SUBMITTING");

    private final HeronPublishAccountMapper accounts;
    private final HeronArticlePublishAttemptMapper attempts;
    private final ArticlePublishProperties policy;

    public HeronPublishAccount find(String publishAccountId) {
        if (!policy.isAccountRegistryEnabled()) return legacy(publishAccountId);
        return accounts.selectOne(QueryBuilder.lambda(HeronPublishAccount.class)
            .eq(HeronPublishAccount::getPublishAccountId, publishAccountId).build());
    }

    public HeronPublishAccount require(String publishAccountId) {
        HeronPublishAccount account = find(publishAccountId);
        if (account == null) {
            throw new HeronBusinessException(409, "publish_account_missing",
                "平台发布账号未登记：" + publishAccountId);
        }
        return account;
    }

    public List<HeronPublishAccount> list() {
        if (!policy.isAccountRegistryEnabled()) return List.of();
        return accounts.selectList(QueryBuilder.lambda(HeronPublishAccount.class)
            .orderByAsc(HeronPublishAccount::getPublishAccountId).build());
    }

    /** 发布前的账号闸：状态、live、冷却、日配额、最小间隔。 */
    public HeronPublishAccount requirePublishReady(String publishAccountId) {
        HeronPublishAccount account = require(publishAccountId);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (!"ACTIVE".equals(account.getStatus())) {
            throw new HeronBusinessException(409, "publish_account_not_active",
                "平台发布账号不是 ACTIVE：" + account.getStatus());
        }
        if (!Boolean.TRUE.equals(account.getLiveEnabled())) {
            throw new HeronBusinessException(409, "publish_account_live_disabled",
                "平台发布账号未开启 live");
        }
        if (account.getPausedUntil() != null && account.getPausedUntil().isAfter(now)) {
            throw new HeronBusinessException(429, "publish_account_paused",
                "平台发布账号冷却中，原因：" + (account.getPauseReason() == null ? "unknown" : account.getPauseReason()));
        }
        int quota = account.getDailyQuota() == null ? 2 : account.getDailyQuota();
        long accepted = attempts.selectCount(QueryBuilder.lambda(HeronArticlePublishAttempt.class)
            .eq(HeronArticlePublishAttempt::getAccountAlias, publishAccountId)
            .in(HeronArticlePublishAttempt::getStatus, ACCEPTED_STATUSES)
            .ge(HeronArticlePublishAttempt::getSubmittedAt, now.minusHours(24)).build());
        if (accepted >= quota) {
            throw new HeronBusinessException(429, "publish_daily_quota",
                "平台发布账号 24 小时内已达到 " + quota + " 次上限");
        }
        int interval = account.getMinIntervalMinutes() == null ? 60 : account.getMinIntervalMinutes();
        LocalDateTime lastAt = account.getLastPublishAt();
        HeronArticlePublishAttempt last = attempts.selectOne(QueryBuilder.lambda(HeronArticlePublishAttempt.class)
            .eq(HeronArticlePublishAttempt::getAccountAlias, publishAccountId)
            .in(HeronArticlePublishAttempt::getStatus, ACCEPTED_STATUSES)
            .isNotNull(HeronArticlePublishAttempt::getSubmittedAt)
            .orderByDesc(HeronArticlePublishAttempt::getSubmittedAt).last("LIMIT 1").build());
        if (last != null && (lastAt == null || last.getSubmittedAt().isAfter(lastAt))) {
            lastAt = last.getSubmittedAt();
        }
        if (lastAt != null && lastAt.plusMinutes(interval).isAfter(now)) {
            throw new HeronBusinessException(429, "publish_min_interval",
                "平台发布账号距上次发布不足 " + interval + " 分钟");
        }
        return account;
    }

    /** 对账只要求账号存在且未被撤销；PAUSED 也允许只读核对。 */
    public HeronPublishAccount requireInspectable(String publishAccountId) {
        HeronPublishAccount account = require(publishAccountId);
        if ("REVOKED".equals(account.getStatus())) {
            throw new HeronBusinessException(403, "publish_account_revoked", "平台发布账号已撤销");
        }
        return account;
    }

    public void markPublishAccepted(String publishAccountId, LocalDateTime at) {
        if (!policy.isAccountRegistryEnabled()) return;
        HeronPublishAccount account = find(publishAccountId);
        if (account == null) return;
        var patch = new HeronPublishAccount();
        patch.setId(account.getId());
        patch.setLastPublishAt(at);
        patch.setUpdateTime(at);
        accounts.updateById(patch);
    }

    /** 登录失效或风控命中：账号冷却，期间不再启动任何浏览器。 */
    public void pauseForReauth(String publishAccountId, String code) {
        if (!policy.isAccountRegistryEnabled()) return;
        HeronPublishAccount account = find(publishAccountId);
        if (account == null) return;
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        var patch = new HeronPublishAccount();
        patch.setId(account.getId());
        patch.setStatus("PAUSED");
        patch.setPausedUntil(now.plusMinutes(policy.getPausedAfterNeedReauthMinutes()));
        patch.setPauseReason(code == null ? "need_reauth" : code);
        patch.setUpdateTime(now);
        accounts.updateById(patch);
        log.warn("平台发布账号已暂停冷却 account={} code={} until={}",
            publishAccountId, code, patch.getPausedUntil());
    }

    public void activate(String publishAccountId, boolean liveEnabled, long actor) {
        HeronPublishAccount account = require(publishAccountId);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        accounts.update(null, com.baomidou.mybatisplus.core.toolkit.Wrappers.lambdaUpdate(HeronPublishAccount.class)
            .eq(HeronPublishAccount::getId, account.getId())
            .set(HeronPublishAccount::getStatus, "ACTIVE")
            .set(HeronPublishAccount::getLiveEnabled, liveEnabled)
            .set(HeronPublishAccount::getPausedUntil, null)
            .set(HeronPublishAccount::getPauseReason, null)
            .set(HeronPublishAccount::getUpdateBy, actor)
            .set(HeronPublishAccount::getUpdateTime, now));
    }

    /** 注册表关闭时的兼容账号：只用于旧 account.json 回滚路径，不产生 DB 行。 */
    private HeronPublishAccount legacy(String publishAccountId) {
        var account = new HeronPublishAccount();
        account.setPublishAccountId(publishAccountId);
        account.setPlatform("TOUTIAO");
        account.setStatus("ACTIVE");
        account.setLiveEnabled(true);
        account.setDailyQuota(2);
        account.setMinIntervalMinutes(60);
        return account;
    }
}
