package org.dromara.heron.article.publish;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.redis.utils.RedisUtils;
import org.dromara.heron.config.properties.ArticlePublishProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.redisson.api.RBucket;
import org.redisson.api.RScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * 平台发布账号级互斥租约。
 *
 * <p>这里的账号是平台发布账号（如头条号），不是登录 Heron 的系统用户。
 * 手动发布、自动发布、对账和 bootstrap 共用同一把锁，避免同时打开同一个 Playwright profile。
 * Redis 不可用时失败关闭：宁可拒绝发布，也不让两个进程同时点发布。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PublishLeaseService {

    private static final String KEY_PREFIX = "heron:publish:lease:";
    private static final String RELEASE_SCRIPT = """
        if redis.call('get', KEYS[1]) == ARGV[1] then
            return redis.call('del', KEYS[1])
        else
            return 0
        end
        """;

    private final ArticlePublishProperties properties;

    /** 只读检查账号是否已有发布/对账任务；Redis 不可用时按忙处理，避免自动线白产一篇稿。 */
    public boolean isBusy(String publishAccount) {
        try {
            return RedisUtils.getClient().getBucket(key(publishAccount)).isExists();
        } catch (RuntimeException e) {
            log.error("发布租约状态不可读 publishAccount={} reason={}", publishAccount, e.getClass().getSimpleName());
            throw new HeronBusinessException(503, "publish_lease_unavailable",
                "发布租约不可用，暂停自动发布");
        }
    }

    /** 返回租约 token；返回 null 表示账号已有其他发布任务在跑。 */
    public String tryAcquire(String publishAccount) {
        return tryAcquireKey(publishAccount);
    }

    /** dispatcher 自己的全局锁；账号名不允许下划线，因此不会和真实账号冲突。 */
    public String tryAcquireDispatch() {
        return tryAcquireKey("__dispatch__");
    }

    public void releaseDispatch(String token) {
        releaseKey("__dispatch__", token);
    }

    private String tryAcquireKey(String name) {
        String token = UUID.randomUUID().toString();
        try {
            RBucket<String> bucket = RedisUtils.getClient().getBucket(key(name));
            boolean acquired = bucket.setIfAbsent(token, Duration.ofSeconds(properties.effectiveLeaseTtlSeconds()));
            return acquired ? token : null;
        } catch (RuntimeException e) {
            log.error("发布租约获取失败 name={} reason={}", name, e.getClass().getSimpleName());
            throw new HeronBusinessException(503, "publish_lease_unavailable",
                "发布租约不可用，拒绝启动发布");
        }
    }

    /** 续租；token 不匹配或 Redis 不可用时返回 false，由调用方停止后续外部动作。 */
    public boolean renew(String publishAccount, String token) {
        if (token == null) return false;
        try {
            RBucket<String> bucket = RedisUtils.getClient().getBucket(key(publishAccount));
            if (!bucket.compareAndSet(token, token)) return false;
            bucket.expire(Duration.ofSeconds(properties.effectiveLeaseTtlSeconds()));
            return true;
        } catch (RuntimeException e) {
            log.warn("发布租约续租失败 publishAccount={} reason={}", publishAccount, e.getClass().getSimpleName());
            return false;
        }
    }

    /** 只释放自己持有的租约；释放失败只记日志，不能让业务结果被 Redis 异常覆盖。 */
    public void release(String publishAccount, String token) {
        releaseKey(publishAccount, token);
    }

    private void releaseKey(String name, String token) {
        if (token == null) return;
        try {
            RedisUtils.getClient().getScript().eval(RScript.Mode.READ_WRITE, RELEASE_SCRIPT,
                RScript.ReturnType.LONG, List.of(key(name)), token);
        } catch (RuntimeException e) {
            log.warn("发布租约释放失败 name={} reason={}", name, e.getClass().getSimpleName());
        }
    }

    private static String key(String publishAccount) {
        return KEY_PREFIX + publishAccount;
    }
}
