package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashSet;
import java.util.Set;

/** 头条图文发布边界：Prepare 可离线，Submit 只对白名单账号和显式开启的线上开关开放。 */
@Data
@ConfigurationProperties(prefix = "heron.publish.toutiao")
public class ArticlePublishProperties {
    /** 总开关；关闭后手动和自动 dispatcher 都不再启动浏览器。 */
    private boolean enabled = true;
    private int requestTimeoutSeconds = 240;
    /** 账号租约 TTL；必须覆盖一次 worker 的最长执行时间，默认 300 秒。 */
    private int leaseTtlSeconds = 300;
    private boolean reconcileEnabled = true;
    /** 手动出口开关；自动出口仍由 heron.news.auto.live-enabled 控制。 */
    private boolean liveEnabled = false;
    private Set<String> allowedAccounts = new LinkedHashSet<>();
    private String browserProfileConfig;
    private String script = "data/tools/toutiao/publish.mjs";
    private String loginScript = "data/tools/toutiao/login.mjs";
    private long maxImageBytes = 5 * 1024 * 1024;

    /** 账号/审批/会话注册表；关闭时退回旧 account.json 行为，便于回滚。 */
    private boolean accountRegistryEnabled = true;
    /** 上线初期需要录入 DB 审批；测试或回滚可关。 */
    private boolean requireApproval = true;
    /** 点击前失败最多尝试次数；点击后 UNKNOWN 永不自动重试。 */
    private int maxAttempts = 3;
    private int retryBaseMinutes = 10;
    private int retryMaxMinutes = 120;
    private int retryJitterSeconds = 120;
    /** 登录态超过该时长未验证就拒绝发布，避免反复开浏览器试探。 */
    private int sessionVerifyIntervalMinutes = 1440;
    /** need_reauth 后账号冷却时长；期间不再启动浏览器。 */
    private int pausedAfterNeedReauthMinutes = 1440;
    /** 每次 dispatcher 最多处理一条，配合日配额和最小间隔避免连发。 */
    private int dispatchBatchSize = 1;
    private String dispatchCron = "0 */5 * * * *";
    /** 自动入队后随机延迟 0..N 分钟，避免每个槽位整点同时点发布。 */
    private int autoEnqueueJitterMinutes = 10;
    /** 人工登录 bootstrap 的最长等待时间。 */
    private int bootstrapTimeoutSeconds = 600;

    /** 租约至少比一次 worker 超时多 60 秒，避免 worker 还没退出租约就过期。 */
    public int effectiveLeaseTtlSeconds() {
        return Math.max(leaseTtlSeconds, requestTimeoutSeconds + 60);
    }
}
