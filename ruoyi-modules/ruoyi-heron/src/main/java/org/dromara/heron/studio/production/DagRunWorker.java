package org.dromara.heron.studio.production;

import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.bo.ProductionFailureBo;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.api.IProductionExecutionService;
import org.dromara.heron.api.IProductionPipeline;
import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.domain.enums.RunTaskStatus;
import org.dromara.heron.domain.vo.RunTaskVo;
import org.dromara.heron.kernel.run.ProductionRecoveryService;
import org.dromara.heron.kernel.run.RunCompletionService;
import org.dromara.heron.kernel.run.RunFailureService;
import org.dromara.heron.kernel.support.ProductionArtifactService;
import org.dromara.heron.kernel.support.ProductionProcessService;
import org.dromara.heron.kernel.support.ProductionUsageService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationContext;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * M2 DAG Worker：接管 vibe_video 队列，按 11 个阶段节点顺序执行，并写 RunTask / Attempt / Event。
 *
 * <p>Run 仍复用现有 {@link IProductionExecutionService} 的 claim/lease/succeed/fail 语义；
 * 一次领取内按 {@link IRunTaskService#nextReady(long)} 推进节点，节点失败只重跑该节点及其下游。
 * 旧 Run 若已有 {@code run.pipeline} 单节点，则继续整条 pipeline 执行。
 */
@Slf4j
public class DagRunWorker {

    private static final int POLL_SECONDS = 5;
    private static final int HEARTBEAT_SECONDS = 10;
    private static final String PIPELINE_BEAN = "vibeVideoPipeline";

    private final ApplicationContext pipelines;
    private final IProductionExecutionService execution;
    private final ProductionProcessService processes;
    private final ProductionRecoveryService recovery;
    private final ProductionUsageService usage;
    private final ProductionArtifactService artifacts;
    private final IRunTaskService runTasks;
    private final RunCompletionService completion;
    private final RunFailureService failure;
    private final ScheduledExecutorService scheduler;
    private final ExecutorService workers = new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(2), runnable -> {
            Thread thread = new Thread(runnable, "heron-dag-worker");
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
    private final AtomicBoolean busy = new AtomicBoolean();
    private final Semaphore slots = new Semaphore(2);
    private final String workerId = UUID.randomUUID().toString();

    public DagRunWorker(ApplicationContext pipelines,
                        IProductionExecutionService execution,
                        ProductionProcessService processes,
                        ProductionRecoveryService recovery,
                        ProductionUsageService usage,
                        ProductionArtifactService artifacts,
                        IRunTaskService runTasks,
                        RunCompletionService completion,
                        RunFailureService failure,
                        @Qualifier("scheduledExecutorService") ScheduledExecutorService scheduler) {
        this.pipelines = pipelines;
        this.execution = execution;
        this.processes = processes;
        this.recovery = recovery;
        this.usage = usage;
        this.artifacts = artifacts;
        this.runTasks = runTasks;
        this.completion = completion;
        this.failure = failure;
        this.scheduler = scheduler;
    }

    @PostConstruct
    public void start() {
        scheduler.scheduleWithFixedDelay(this::tick, 0, POLL_SECONDS, TimeUnit.SECONDS);
        log.info("Heron DAG worker 已启用 workerId={}", workerId);
    }

    @PreDestroy
    public void stop() {
        workers.shutdownNow();
    }

    void tick() {
        try {
            poll();
        } catch (RuntimeException e) {
            log.warn("DAG 领取失败", e);
        }
    }

    /**
     * 领取 vibe_video 队首任务并交给本地工作线程。
     *
     * @return 是否已领取并提交
     */
    public boolean poll() {
        if (!busy.compareAndSet(false, true)) {
            return false;
        }
        if (!slots.tryAcquire()) {
            busy.set(false);
            return false;
        }
        boolean submitted = false;
        try {
            IProductionPipeline pipeline = pipeline();
            if (pipeline == null) {
                return false;
            }
            Optional<ProductionRunVo> claimed = execution.claim(ProductionBizType.vibe_video);
            if (claimed.isEmpty()) {
                return false;
            }
            ProductionRunVo claimedRun = claimed.get();
            // 阶段 DAG 的工作目录跨 attempt 稳定；Run 的 fencing token 与 attemptNo 不变。
            ProductionRunVo run = new ProductionRunVo(claimedRun.taskId(), claimedRun.bizType(), claimedRun.bizId(),
                claimedRun.versionId(), claimedRun.attemptNo(), claimedRun.runToken(), claimedRun.inputJson(), true);
            runTasks.recoverStale(run.taskId(), run.runToken());
            runTasks.planPipelineTasks(run.taskId());
            HeronRunTask task = runTasks.nextReady(run.taskId());
            if (task == null) {
                log.warn("DAG 领取后没有就绪节点 runId={}", run.taskId());
                execution.fail(run, new ProductionFailureBo("run_task_missing", null, null,
                    "Run 没有可执行的阶段节点", false));
                return false;
            }
            HeronRunTask running = runTasks.startAttempt(task.getId(), run, workerId);
            if (running == null) {
                log.warn("DAG 子任务启动失败 runId={} taskId={}", run.taskId(), task.getId());
                execution.fail(run, new ProductionFailureBo("run_task_missing", null, null,
                    "Run 子任务不存在", false));
                return false;
            }
            try {
                workers.execute(() -> {
                    try {
                        execute(run, running, pipeline);
                    } finally {
                        busy.set(false);
                        slots.release();
                    }
                });
                submitted = true;
            } catch (RuntimeException e) {
                log.warn("DAG 本地执行器拒绝提交，等待租约恢复: taskId={}", run.taskId(), e);
            }
            return submitted;
        } finally {
            if (!submitted) {
                busy.set(false);
                slots.release();
            }
        }
    }

    /** 心跳失败即停止本地执行；终结没落库时再走取消收尾，状态不明不改终态。 */
    private void execute(ProductionRunVo run, HeronRunTask first, IProductionPipeline pipeline) {
        Thread worker = Thread.currentThread();
        var current = new java.util.concurrent.atomic.AtomicReference<>(first);
        ScheduledFuture<?> heartbeat = scheduler.scheduleAtFixedRate(() -> {
            try {
                HeronRunTask task = current.get();
                if (!execution.heartbeat(run.taskId(), run.runToken())
                    || (task != null && !runTasks.heartbeat(task))) {
                    processes.stopAndConfirm(run);
                    worker.interrupt();
                }
            } catch (RuntimeException e) {
                log.warn("DAG 心跳失败，停止本地执行: taskId={}", run.taskId());
                processes.stopAndConfirm(run);
                worker.interrupt();
            }
        }, HEARTBEAT_SECONDS, HEARTBEAT_SECONDS, TimeUnit.SECONDS);

        boolean applied = false;
        HeronRunTask task = first;
        String priorState = priorState(run, task);
        try {
            while (task != null) {
                String nodeKey = task.getNodeKey();
                boolean legacy = "run.pipeline".equals(nodeKey);
                ProductionResultVo result = legacy ? pipeline.execute(run) : stage(run, nodeKey, priorState);
                if (legacy || VibeStageOrchestrator.FINALIZE.equals(nodeKey)) {
                    // 终结前停掉节点心跳，避免 succeeded 清掉 lease 后被误判为执行权失效。
                    current.set(null);
                    applied = completion.complete(run, task, result);
                    if (applied) {
                        try {
                            artifacts.clearStageWorkDirectory(run);
                        } catch (RuntimeException e) {
                            log.warn("阶段工作目录清理失败，不影响已落库的 Run: runId={}", run.taskId(), e);
                        }
                    }
                    break;
                }
                current.set(null);
                runTasks.succeed(task, result, run.versionId());
                priorState = result.stateJson();
                task = null;
                HeronRunTask next = runTasks.nextReady(run.taskId());
                if (next == null) {
                    throw new HeronBusinessException(409, "run_task_missing", "阶段节点耗尽但 Run 未终结");
                }
                task = runTasks.startAttempt(next.getId(), run, workerId);
                if (task == null) {
                    throw new HeronBusinessException(409, "run_task_missing", "下一阶段节点无法启动");
                }
                current.set(task);
            }
        } catch (HeronBusinessException e) {
            current.set(null);
            applied = failWithUsage(run, task, e.getCode(), e.getMessage());
        } catch (Exception e) {
            log.warn("DAG 阶段执行失败: taskId={}", run.taskId(), e);
            current.set(null);
            applied = failWithUsage(run, task, "production_pipeline_error", "阶段执行失败");
        } finally {
            heartbeat.cancel(false);
            artifacts.releaseAttempt(run, applied);
        }

        if (!applied) {
            Thread.interrupted();
            recovery.finishCancelledRun(run);
            if (task != null) {
                runTasks.cancelled(task);
            }
        }
    }

    private boolean failWithUsage(ProductionRunVo run, HeronRunTask task, String code, String reason) {
        boolean externalUnknown;
        if (run.staged()) {
            // 阶段重试是 DAG 的核心能力：上游已发生的模型调用不应把整条 Run 标成不可重试。
            // 真正未知的副作用必须由阶段显式抛 external_outcome_unknown，不能靠历史调用数推断。
            externalUnknown = "external_outcome_unknown".equals(code);
        } else {
            try {
                externalUnknown = usage.startedCount(run.taskId(), run.attemptNo()) > 0;
            } catch (RuntimeException e) {
                log.warn("读取外部调用状态失败: taskId={}", run.taskId());
                externalUnknown = true;
            }
        }
        if (externalUnknown) {
            try {
                usage.markAttemptUnknownOnFailure(run);
            } catch (RuntimeException e) {
                log.warn("外部调用标记未知失败: taskId={}", run.taskId());
            }
        }
        try {
            return failure.fail(run, task, new ProductionFailureBo(code, null, null, reason, externalUnknown));
        } catch (HeronBusinessException e) {
            return false;
        }
    }

    private IProductionPipeline pipeline() {
        try {
            return pipelines.getBean(PIPELINE_BEAN, IProductionPipeline.class);
        } catch (org.springframework.beans.BeansException e) {
            return null;
        }
    }

    /** 阶段执行走持有服务实例的 videoDelivery Bean，而不是无状态的 vibeVideo lambda。 */
    private ProductionResultVo stage(ProductionRunVo run, String nodeKey, String priorStateJson) {
        try {
            return pipelines.getBean("videoDelivery", NewsProductionPipeline.class)
                .executeStage(run, nodeKey, priorStateJson);
        } catch (org.springframework.beans.BeansException e) {
            throw new HeronBusinessException(503, "pipeline_unavailable", "阶段执行器未就绪：" + nodeKey, e);
        }
    }

    /**
     * 从数据库找当前节点之前最近一个已成功节点的状态快照。
     *
     * <p>进程重启后内存里的 {@code priorState} 会丢；这里让 DAG 从 DB 恢复，而不是依赖工作目录。
     */
    private String priorState(ProductionRunVo run, HeronRunTask current) {
        if (current == null || current.getPriority() == null) {
            return null;
        }
        return runTasks.queryTasks(run.taskId()).stream()
            .filter(task -> task.getPriority() != null && task.getPriority() < current.getPriority())
            .filter(task -> RunTaskStatus.succeeded.name().equals(task.getStatus()))
            .max(java.util.Comparator.comparingInt(RunTaskVo::getPriority))
            .map(RunTaskVo::getOutputSnapshot)
            .orElse(null);
    }
}
