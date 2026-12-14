package org.dromara.heron.article.publish.account;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.ArticlePublishProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronPublishSession;
import org.dromara.heron.persistence.mapper.HeronPublishSessionMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 平台登录态闸。
 *
 * <p>不在每次发布前反复开浏览器 verify：bootstrap 或一次成功发布刷新 lastVerifiedAt，
 * 超过 verify-interval 就判定 stale 并拒绝启动浏览器，等人工重新登录。这样既避免账号被风控，
 * 也避免把“登录态检查”变成新的高频请求。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PublishSessionService {

    private final HeronPublishSessionMapper sessions;
    private final PublishAccountService accounts;
    private final ArticlePublishProperties policy;

    public HeronPublishSession current(String publishAccountId) {
        HeronPublishSession session = sessions.selectOne(QueryBuilder.lambda(HeronPublishSession.class)
            .eq(HeronPublishSession::getPublishAccountId, publishAccountId).build());
        if (session != null) return session;
        return create(publishAccountId);
    }

    public int generation(String publishAccountId) {
        if (!policy.isAccountRegistryEnabled()) return 1;
        HeronPublishSession session = current(publishAccountId);
        return session.getGeneration() == null ? 1 : session.getGeneration();
    }

    /** 发布前只读检查；不启动浏览器。过期/代际不匹配直接拒绝。 */
    public HeronPublishSession requireUsable(String publishAccountId, Integer requiredGeneration) {
        if (!policy.isAccountRegistryEnabled()) return null;
        HeronPublishSession session = current(publishAccountId);
        if (!"VALID".equals(session.getStatus())) {
            throw new HeronBusinessException(409, "publish_session_invalid",
                "平台登录态不是 VALID：" + session.getStatus());
        }
        int expected = requiredGeneration == null ? 0 : requiredGeneration;
        int actual = session.getGeneration() == null ? 1 : session.getGeneration();
        if (expected > 0 && expected != actual) {
            throw new HeronBusinessException(409, "publish_session_generation",
                "平台登录态代际已变化，请重新 prepare");
        }
        LocalDateTime last = session.getLastVerifiedAt();
        if (last == null || last.plusMinutes(policy.getSessionVerifyIntervalMinutes()).isBefore(LocalDateTime.now(ZoneOffset.UTC))) {
            throw new HeronBusinessException(409, "publish_session_stale",
                "平台登录态超过 " + policy.getSessionVerifyIntervalMinutes() + " 分钟未验证，请人工重新登录");
        }
        return session;
    }

    /** 人工 verify 成功：只刷新验证时间，不改变 generation。 */
    public void markVerified(String publishAccountId, String browserVersion, long actor) {
        if (!policy.isAccountRegistryEnabled()) return;
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        sessions.update(null, Wrappers.lambdaUpdate(HeronPublishSession.class)
            .eq(HeronPublishSession::getPublishAccountId, publishAccountId)
            .set(HeronPublishSession::getStatus, "VALID")
            .set(HeronPublishSession::getLastVerifiedAt, now)
            .set(HeronPublishSession::getLastResultCode, null)
            .set(HeronPublishSession::getBrowserVersion, browserVersion)
            .set(HeronPublishSession::getUpdateBy, actor)
            .set(HeronPublishSession::getUpdateTime, now));
    }

    /** 成功受理/发布后刷新验证时间，避免为了“保鲜”再开一次浏览器。 */
    public void markUsed(String publishAccountId, Integer generation) {
        if (!policy.isAccountRegistryEnabled()) return;
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        sessions.update(null, Wrappers.lambdaUpdate(HeronPublishSession.class)
            .eq(HeronPublishSession::getPublishAccountId, publishAccountId)
            .eq(generation != null, HeronPublishSession::getGeneration, generation)
            .set(HeronPublishSession::getLastVerifiedAt, now)
            .set(HeronPublishSession::getStatus, "VALID")
            .set(HeronPublishSession::getUpdateTime, now));
    }

    public void markExpired(String publishAccountId, String code) {
        if (!policy.isAccountRegistryEnabled()) return;
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        sessions.update(null, Wrappers.lambdaUpdate(HeronPublishSession.class)
            .eq(HeronPublishSession::getPublishAccountId, publishAccountId)
            .set(HeronPublishSession::getStatus, "EXPIRED")
            .set(HeronPublishSession::getLastResultCode, code)
            .set(HeronPublishSession::getUpdateTime, now));
    }

    /** 人工登录成功后调用：generation+1，旧 attempt 的代际自动失效。 */
    public HeronPublishSession bootstrapSucceeded(String publishAccountId, String browserVersion, long actor) {
        HeronPublishSession session = current(publishAccountId);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        sessions.update(null, Wrappers.lambdaUpdate(HeronPublishSession.class)
            .eq(HeronPublishSession::getPublishAccountId, publishAccountId)
            .setSql("generation = generation + 1")
            .set(HeronPublishSession::getStatus, "VALID")
            .set(HeronPublishSession::getLastVerifiedAt, now)
            .set(HeronPublishSession::getLastResultCode, null)
            .set(HeronPublishSession::getBrowserVersion, browserVersion)
            .set(HeronPublishSession::getProfileUpdatedAt, now)
            .set(HeronPublishSession::getUpdateBy, actor)
            .set(HeronPublishSession::getUpdateTime, now));
        log.info("平台登录态已更新 account={} oldGeneration={} actor={}", publishAccountId, session.getGeneration(), actor);
        return current(publishAccountId);
    }

    private HeronPublishSession create(String publishAccountId) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        var session = new HeronPublishSession();
        session.setId(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId());
        session.setPublishAccountId(publishAccountId);
        session.setGeneration(1);
        session.setStatus("UNKNOWN");
        session.setCreateTime(now);
        session.setUpdateTime(now);
        try {
            sessions.insert(session);
            return session;
        } catch (DuplicateKeyException e) {
            return sessions.selectOne(QueryBuilder.lambda(HeronPublishSession.class)
                .eq(HeronPublishSession::getPublishAccountId, publishAccountId).build());
        }
    }
}
