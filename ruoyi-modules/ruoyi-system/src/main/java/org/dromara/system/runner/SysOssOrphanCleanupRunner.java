package org.dromara.system.runner;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.dromara.system.config.SysOssCleanupProperties;
import org.dromara.system.service.ISysOssCleanupService;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * sys_oss 孤儿行清理调度器。
 *
 * <p>复用全局 scheduledExecutorService，与 heron 的产物清理同款
 * scheduleWithFixedDelay；默认关闭，配置开启后先跑 dry-run。</p>
 *
 * @author heron
 */
@Slf4j
public class SysOssOrphanCleanupRunner {

    private final ISysOssCleanupService cleanupService;

    private final SysOssCleanupProperties properties;

    private final ScheduledExecutorService scheduler;

    public SysOssOrphanCleanupRunner(ISysOssCleanupService cleanupService,
                                     SysOssCleanupProperties properties,
                                     ScheduledExecutorService scheduler) {
        this.cleanupService = cleanupService;
        this.properties = properties;
        this.scheduler = scheduler;
    }

    /**
     * 应用启动后按配置注册周期任务。
     */
    @PostConstruct
    public void start() {
        if (!properties.isEnabled()) {
            log.info("sys_oss 孤儿清理未启用（system.oss.cleanup.enabled=false）");
            return;
        }
        long initialMinutes = Math.max(0, properties.getInitialDelayMinutes());
        long intervalMinutes = Math.max(1, properties.getIntervalHours()) * 60L;
        scheduler.scheduleWithFixedDelay(this::tick, initialMinutes, intervalMinutes, TimeUnit.MINUTES);
        log.info("sys_oss 孤儿清理已启用：initialDelay={}min interval={}min dryRun={} graceDays={}",
            initialMinutes, intervalMinutes, properties.isDryRun(), properties.getGraceDays());
    }

    /**
     * 执行一次调度；异常只记录，不打断后续周期。
     */
    public void tick() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            cleanupService.runOnce();
        } catch (RuntimeException e) {
            log.warn("sys_oss 孤儿清理本轮失败", e);
        }
    }
}
