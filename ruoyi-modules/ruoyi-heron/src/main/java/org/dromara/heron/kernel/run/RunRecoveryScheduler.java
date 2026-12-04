package org.dromara.heron.kernel.run;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.api.IProductionExecutionService;
import org.dromara.heron.kernel.observability.RunMetrics;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * 唯一的恢复扫描器：过期租约回收与 cancelling 收尾只在这里跑。
 *
 * <p>以前 legacy {@code ProductionRunner} 与 {@code DagRunWorker} 各自每 5 秒扫一次，
 * 两个 worker 会重复处理同一批过期任务。恢复是横切能力，不属于某个队列。
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "heron.production", name = "worker-enabled", havingValue = "true")
public class RunRecoveryScheduler {

    private static final int INTERVAL_SECONDS = 5;

    private final IProductionExecutionService execution;
    private final ProductionRecoveryService recovery;
    private final ScheduledExecutorService scheduler;
    private final RunMetrics metrics;
    private ScheduledFuture<?> future;

    /** 兼容单测：不导出指标。 */
    public RunRecoveryScheduler(IProductionExecutionService execution,
                                ProductionRecoveryService recovery,
                                @Qualifier("scheduledExecutorService") ScheduledExecutorService scheduler) {
        this(execution, recovery, scheduler, RunMetrics.noop());
    }

    @Autowired
    public RunRecoveryScheduler(IProductionExecutionService execution,
                                ProductionRecoveryService recovery,
                                @Qualifier("scheduledExecutorService") ScheduledExecutorService scheduler,
                                RunMetrics metrics) {
        this.execution = execution;
        this.recovery = recovery;
        this.scheduler = scheduler;
        this.metrics = metrics;
    }

    @PostConstruct
    public void start() {
        future = scheduler.scheduleWithFixedDelay(this::tick, 0, INTERVAL_SECONDS, TimeUnit.SECONDS);
        log.info("Heron 恢复扫描已启用（本进程唯一实例，每 {} 秒）", INTERVAL_SECONDS);
    }

    @PreDestroy
    public void stop() {
        if (future != null) {
            future.cancel(false);
        }
    }

    void tick() {
        boolean partial = false;
        try {
            execution.recoverExpired();
        } catch (RuntimeException e) {
            partial = true;
            log.warn("生产恢复扫描失败", e);
        }
        try {
            recovery.recoverCancelling();
        } catch (RuntimeException e) {
            partial = true;
            log.warn("取消收尾扫描失败", e);
        }
        metrics.recoveryTick(partial ? "partial" : "ok");
    }
}
