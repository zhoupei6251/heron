package org.dromara.heron.kernel.execution;

import org.dromara.heron.kernel.support.ProductionProcessService;
import org.dromara.heron.kernel.run.ProductionRecoveryService;
import org.dromara.heron.kernel.schedule.HeronScheduleRegistry;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import org.dromara.heron.kernel.support.ProductionUsageService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.bo.ProductionFailureBo;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.api.IProductionExecutionService;
import org.dromara.heron.api.IProductionPipeline;
import org.springframework.context.ApplicationContext;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 轻量调度：每条流水线最多一个本地执行槽，心跳失败即停止，无法确认就不改终态。
 */
@Slf4j
public class ProductionRunner {

    private static final int POLL_SECONDS = 5;
    private static final int HEARTBEAT_SECONDS = 10;

    private final ApplicationContext pipelines;
    private final IProductionExecutionService execution;
    private final ProductionProcessService processes;
    private final ProductionRecoveryService recovery;
    private final ProductionUsageService usage;
    private final ProductionArtifactService artifacts;
    private final HeronScheduleRegistry schedule;
    /** 与 DAG Worker 共享的工作执行器；线程模式与并发上限由配置决定。 */
    private final ProductionWorkerExecutor workerExecutor;
    private final Map<ProductionBizType, AtomicBoolean> busy = new EnumMap<>(ProductionBizType.class);
    private final java.util.concurrent.Semaphore workerSlots = new java.util.concurrent.Semaphore(4);
    /** DAG 开启后旧 Runner 跳过 vibe_video，避免与 DagRunWorker 抢同一条队列。 */
    private final boolean dagEnabled;

    public ProductionRunner(ApplicationContext pipelines,
                            IProductionExecutionService execution,
                            ProductionProcessService processes,
                            ProductionRecoveryService recovery,
                            ProductionUsageService usage,
                            ProductionArtifactService artifacts,
                            HeronScheduleRegistry schedule) {
        this(pipelines, execution, processes, recovery, usage, artifacts, schedule, false);
    }

    public ProductionRunner(ApplicationContext pipelines,
                            IProductionExecutionService execution,
                            ProductionProcessService processes,
                            ProductionRecoveryService recovery,
                            ProductionUsageService usage,
                            ProductionArtifactService artifacts,
                            HeronScheduleRegistry schedule,
                            boolean dagEnabled) {
        this(pipelines, execution, processes, recovery, usage, artifacts, schedule, dagEnabled,
            ProductionWorkerExecutor.defaultPlatform());
    }

    public ProductionRunner(ApplicationContext pipelines,
                            IProductionExecutionService execution,
                            ProductionProcessService processes,
                            ProductionRecoveryService recovery,
                            ProductionUsageService usage,
                            ProductionArtifactService artifacts,
                            HeronScheduleRegistry schedule,
                            boolean dagEnabled,
                            ProductionWorkerExecutor workerExecutor) {
        this.pipelines = pipelines;
        this.execution = execution;
        this.processes = processes;
        this.recovery = recovery;
        this.usage = usage;
        this.artifacts = artifacts;
        this.schedule = schedule;
        this.dagEnabled = dagEnabled;
        this.workerExecutor = workerExecutor;
        for (ProductionBizType type : ProductionBizType.values()) {
            busy.put(type, new AtomicBoolean());
        }
    }

    @PostConstruct
    public void start() {
        schedule.fixedDelay("production-worker", Duration.ZERO, Duration.ofSeconds(POLL_SECONDS), this::tick);
        log.info("Heron legacy 生产 worker 已启用 dagEnabled={}", dagEnabled);
    }

    @PreDestroy
    public void stop() {
        // 工作执行器是与 DAG Worker 共享的单例，关停由 ProductionWorkerExecutor 统一收尾，这里不再各自关池。
    }

    void tick() {
        // creative 开启后新任务只入 vibe_video；legacy 队列仍轮询以排空 queued/running 历史任务。
        for (ProductionBizType type : ProductionBizType.values()) {
            try {
                poll(type);
            } catch (RuntimeException e) {
                log.warn("生产领取失败: type={}", type, e);
            }
        }
    }

    /**
     * 尝试为一条产线领取一个任务并交给本地工作线程。
     *
     * @return 是否已领取并交给本地执行槽
     */
    public boolean poll(ProductionBizType type) {
        // DAG 开启后，vibe_video 与 article_line 都由 DagRunWorker 按阶段图领取；
        // 这里必须同时跳过 article_line，否则两个 Worker 会抢同一条 Run，
        // 旧 ArticlePipeline 会用一次整链执行覆盖阶段账本。
        if (dagEnabled && (type == ProductionBizType.vibe_video || type == ProductionBizType.article_line)) {
            return false;
        }
        AtomicBoolean slot = busy.get(type);
        if (slot == null || !slot.compareAndSet(false, true)) {
            return false;
        }
        if (!workerSlots.tryAcquire()) {
            slot.set(false);
            return false;
        }
        boolean submitted = false;
        try {
            IProductionPipeline pipeline = pipeline(type);
            if (pipeline == null) {
                return false;
            }
            Optional<ProductionRunVo> claimed = execution.claim(type);
            if (claimed.isEmpty()) {
                return false;
            }
            ProductionRunVo run = claimed.get();
            try {
                workerExecutor.execute(ProductionWorkerExecutor.WorkerRole.LEGACY_PRODUCTION, () -> {
                    try {
                        execute(run, pipeline);
                    } finally {
                        slot.set(false);
                        workerSlots.release();
                    }
                });
                submitted = true;
            } catch (RejectedExecutionException e) {
                log.warn("本地执行器停止或拒绝提交，等待租约恢复: taskId={}", run.taskId());
            }
            return submitted;
        } finally {
            if (!submitted) {
                slot.set(false);
                workerSlots.release();
            }
        }
    }

    /**
     * 同步领取并立即执行一条产线任务，供测试或手动触发使用。
     *
     * @return true 表示领到并跑完；false 表示没有可用流水线或没有待领任务
     */
    public boolean runOnce(ProductionBizType type) {
        IProductionPipeline pipeline = pipeline(type);
        if (pipeline == null) {
            return false;
        }
        Optional<ProductionRunVo> claimed = execution.claim(type);
        if (claimed.isEmpty()) {
            return false;
        }
        execute(claimed.get(), pipeline);
        return true;
    }

    /** 心跳失败即停止本地执行；终结没落库时再走取消收尾，状态不明不改终态。 */
    private void execute(ProductionRunVo run, IProductionPipeline pipeline) {
        Thread worker = Thread.currentThread();
        ScheduledFuture<?> heartbeat = schedule.repeating("production-worker-heartbeat",
            Duration.ofSeconds(HEARTBEAT_SECONDS), () -> {
            try {
                if (!execution.heartbeat(run.taskId(), run.runToken())) {
                    processes.stopAndConfirm(run);
                    worker.interrupt();
                }
            } catch (RuntimeException e) {
                log.warn("生产心跳失败，停止本地执行: taskId={}", run.taskId());
                processes.stopAndConfirm(run);
                worker.interrupt();
            }
        });

        boolean applied = false;
        try {
            ProductionResultVo result = pipeline.execute(run);
            applied = execution.succeed(run, result);
        } catch (HeronBusinessException e) {
            applied = failWithUsage(run, e.getCode(), e.getMessage());
        } catch (Exception e) {
            log.warn("生产流水线执行失败: taskId={}", run.taskId(), e);
            applied = failWithUsage(run, "production_pipeline_error", "流水线执行失败");
        } finally {
            heartbeat.cancel(false);
            artifacts.releaseAttempt(run, applied);
        }

        if (!applied) {
            Thread.interrupted();
            recovery.finishCancelledRun(run);
        }
    }

    private boolean failWithUsage(ProductionRunVo run, String code, String reason) {
        boolean externalUnknown;
        try {
            externalUnknown = usage.startedCount(run.taskId(), run.attemptNo()) > 0;
        } catch (RuntimeException e) {
            log.warn("读取外部调用状态失败: taskId={}", run.taskId());
            externalUnknown = true;
        }
        if (externalUnknown) {
            try {
                usage.markAttemptUnknownOnFailure(run);
            } catch (RuntimeException e) {
                log.warn("外部调用标记未知失败: taskId={}", run.taskId());
            }
        }
        try {
            return execution.fail(run, new ProductionFailureBo(code, null, null, reason, externalUnknown));
        } catch (HeronBusinessException e) {
            return false;
        }
    }

    private IProductionPipeline pipeline(ProductionBizType type) {
        String beanName = type.pipelineBean();
        if (beanName == null) {
            return null;
        }
        try {
            return pipelines.getBean(beanName, IProductionPipeline.class);
        } catch (org.springframework.beans.BeansException e) {
            return null;
        }
    }
}
