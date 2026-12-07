package org.dromara.heron.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Locale;

/**
 * 生产工作执行器配置：只管「任务跑在哪种线程上、同时最多跑几条」，不决定业务阶段与领取语义。
 *
 * <pre>
 * heron:
 *   production:
 *     worker:
 *       thread-mode: PLATFORM        # PLATFORM 固定平台线程池（默认）；VIRTUAL 每任务一个虚拟线程
 *       max-concurrent-tasks: 4       # 共享执行器在飞任务许可上限，两条生产 Worker 共用
 * </pre>
 *
 * <p>线程模式取值非法时在绑定期直接抛 {@link IllegalArgumentException}，启动即失败，不静默降级为 PLATFORM。
 */
@ConfigurationProperties(prefix = "heron.production.worker")
public class HeronProductionWorkerProperties {

    /** 工作任务运行的线程模式。 */
    public enum ThreadMode {
        /** 固定大小平台线程池：保留历史线程名与 AbortPolicy 拒绝语义。 */
        PLATFORM,
        /** 每任务一个虚拟线程；并发仍由显式许可上限兜底，不因为线程便宜而无界提交。 */
        VIRTUAL
    }

    /** 默认线程模式：平台线程，与改造前行为一致。 */
    private ThreadMode threadMode = ThreadMode.PLATFORM;

    /** 默认在飞任务上限：改造前 legacy 与 DAG 两个平台池各 2 条，合计 4 条。 */
    private int maxConcurrentTasks = 4;

    public ThreadMode getThreadMode() {
        return threadMode;
    }

    /**
     * 绑定入口：接受配置文件里的字符串，未列入 {@link ThreadMode} 的取值直接拒绝。
     *
     * @param raw 配置原始字符串
     */
    public void setThreadMode(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("heron.production.worker.thread-mode 不能为空，允许 PLATFORM/VIRTUAL");
        }
        ThreadMode mode;
        try {
            mode = ThreadMode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                "heron.production.worker.thread-mode 非法取值: " + raw + "，允许 PLATFORM/VIRTUAL");
        }
        this.threadMode = mode;
    }

    public int getMaxConcurrentTasks() {
        return maxConcurrentTasks;
    }

    public void setMaxConcurrentTasks(int maxConcurrentTasks) {
        if (maxConcurrentTasks < 1) {
            throw new IllegalArgumentException("heron.production.worker.max-concurrent-tasks 必须 >= 1");
        }
        this.maxConcurrentTasks = maxConcurrentTasks;
    }
}
