package org.dromara.heron.article.publish.account;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.ArticleAutoProperties;
import org.dromara.heron.config.properties.ArticlePublishProperties;
import org.dromara.heron.domain.HeronPublishAccount;
import org.dromara.heron.domain.HeronPublishSession;
import org.dromara.heron.persistence.mapper.HeronPublishAccountMapper;
import org.dromara.heron.persistence.mapper.HeronPublishSessionMapper;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

/**
 * 首次启动只登记账号，不自动激活。
 *
 * <p>P2 之后发布资格以 DB 为准；没有 ACTIVE 账号和有效审批时必须拒绝发布。
 * 这样升级后不会因为“旧 account.json 还在”而继续无审计发布。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PublishAccountBootstrap implements ApplicationRunner {

    private final HeronPublishAccountMapper accounts;
    private final HeronPublishSessionMapper sessions;
    private final ArticlePublishProperties publishPolicy;
    private final ArticleAutoProperties autoPolicy;

    @Override
    public void run(ApplicationArguments args) {
        if (!publishPolicy.isAccountRegistryEnabled()) return;
        String accountId = Optional.ofNullable(autoPolicy.getAccount())
            .filter(value -> !value.isBlank())
            .orElseGet(() -> publishPolicy.getAllowedAccounts().stream().findFirst().orElse(null));
        if (accountId == null) {
            log.warn("发布账号注册表已开启，但 heron.news.auto.account 和 allowed-accounts 都没配置");
            return;
        }
        HeronPublishAccount existing = accounts.selectOne(QueryBuilder.lambda(HeronPublishAccount.class)
            .eq(HeronPublishAccount::getPublishAccountId, accountId).build());
        if (existing == null) {
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            var account = new HeronPublishAccount();
            account.setId(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId());
            account.setOwnerId(Math.max(0, autoPolicy.getOwnerId()));
            account.setPublishAccountId(accountId);
            account.setPlatform("TOUTIAO");
            account.setStatus("DRAFT");
            account.setProfileRef(accountId);
            account.setExpectedIdentity("");
            account.setIdentityMatch("EXACT");
            account.setLiveEnabled(false);
            account.setDailyQuota(2);
            account.setMinIntervalMinutes(60);
            account.setCreateBy(autoPolicy.getOwnerId());
            account.setUpdateBy(autoPolicy.getOwnerId());
            account.setCreateTime(now);
            account.setUpdateTime(now);
            accounts.insert(account);
            log.warn("已登记平台发布账号但未激活 account={}。请录入 PUBLISH/TAKEDOWN 审批并执行 bootstrap 后再开 live。", accountId);
        }
        HeronPublishSession session = sessions.selectOne(QueryBuilder.lambda(HeronPublishSession.class)
            .eq(HeronPublishSession::getPublishAccountId, accountId).build());
        if (session == null) {
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            var row = new HeronPublishSession();
            row.setId(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId());
            row.setPublishAccountId(accountId);
            row.setGeneration(1);
            row.setStatus("UNKNOWN");
            row.setCreateBy(autoPolicy.getOwnerId());
            row.setUpdateBy(autoPolicy.getOwnerId());
            row.setCreateTime(now);
            row.setUpdateTime(now);
            sessions.insert(row);
        }
    }
}
