package org.dromara.heron.kernel.execution;

import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.bo.ProductionFailureBo;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.api.IProductionExecutionService;
import org.dromara.heron.api.IProductionPipeline;
import org.dromara.heron.api.IProductionStageExecutor;
import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.kernel.run.ProductionRecoveryService;
import org.dromara.heron.kernel.run.RunCompletionService;
import org.dromara.heron.kernel.run.RunFailureService;
import org.dromara.heron.kernel.run.StageOutputCache;
import org.dromara.heron.kernel.schedule.HeronScheduleRegistry;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import org.dromara.heron.kernel.support.ProductionProcessService;
import org.dromara.heron.kernel.support.ProductionUsageService;
import org.springframework.context.ApplicationContext;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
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
    private static final tools.jackson.databind.json.JsonMapper JSON =
        tools.jackson.databind.json.JsonMapper.builder().build();

    private final ApplicationContext pipelines;
    private final StageExecutorRegistry stageExecutors;
    private final IProductionExecutionService execution;
    private final ProductionProcessService processes;
    private final ProductionRecoveryService recovery;
    private final ProductionUsageService usage;
    private final ProductionArtifactService artifacts;
    private final IRunTaskService runTasks;
    private final RunCompletionService completion;
    private final RunFailureService failure;
    private final StageOutputCache stageCache;
    private final HeronScheduleRegistry schedule;
    /** 与 legacy Worker 共享的工作执行器；线程模式与并发上限由配置决定。 */
    private final ProductionWorkerExecutor workerExecutor;
    private final AtomicBoolean busy = new AtomicBoolean();
    private final Semaphore slots = new Semaphore(2);
    private final String workerId = UUID.randomUUID().toString();

    public DagRunWorker(ApplicationContext pipelines,
                        StageExecutorRegistry stageExecutors,
                        IProductionExecutionService execution,
                        ProductionProcessService processes,
                        ProductionRecoveryService recovery,
                        ProductionUsageService usage,
                        ProductionArtifactService artifacts,
                        IRunTaskService runTasks,
                        RunCompletionService completion,
                        RunFailureService failure,
                        StageOutputCache stageCache,
                        HeronScheduleRegistry schedule) {
        this(pipelines, stageExecutors, execution, processes, recovery, usage, artifacts, runTasks,
            completion, failure, stageCache, schedule, ProductionWorkerExecutor.defaultPlatform());
    }

    public DagRunWorker(ApplicationContext pipelines,
                        StageExecutorRegistry stageExecutors,
                        IProductionExecutionService execution,
                        ProductionProcessService processes,
                        ProductionRecoveryService recovery,
                        ProductionUsageService usage,
                        ProductionArtifactService artifacts,
                        IRunTaskService runTasks,
                        RunCompletionService completion,
                        RunFailureService failure,
                        StageOutputCache stageCache,
                        HeronScheduleRegistry schedule,
                        ProductionWorkerExecutor workerExecutor) {
        this.pipelines = pipelines;
        this.stageExecutors = stageExecutors;
        this.execution = execution;
        this.processes = processes;
        this.recovery = recovery;
        this.usage = usage;
        this.artifacts = artifacts;
        this.runTasks = runTasks;
        this.completion = completion;
        this.failure = failure;
        this.stageCache = stageCache;
        this.schedule = schedule;
        this.workerExecutor = workerExecutor;
    }

    @PostConstruct
    public void start() {
        schedule.fixedDelay("production-dag-worker", Duration.ZERO, Duration.ofSeconds(POLL_SECONDS), this::tick);
        log.info("Heron DAG worker 已启用 workerId={}", workerId);
    }

    @PreDestroy
    public void stop() {
        // 工作执行器是与 legacy Worker 共享的单例，关停由 ProductionWorkerExecutor 统一收尾，这里不再各自关池。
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
            // 视频与图文共用同一个 DAG Worker；空队列继续看下一条线，避免两条线互相饿死。
            for (ProductionBizType type : List.of(ProductionBizType.vibe_video, ProductionBizType.article_line)) {
                IProductionPipeline pipeline = pipeline(type);
                if (pipeline == null) {
                    continue;
                }
                Optional<ProductionRunVo> claimed = execution.claim(type);
                if (claimed.isEmpty()) {
                    continue;
                }
                submitted = submit(claimed.get(), pipeline);
                return submitted;
            }
            return false;
        } finally {
            if (!submitted) {
                busy.set(false);
                slots.release();
            }
        }
    }

    private boolean submit(ProductionRunVo claimedRun, IProductionPipeline pipeline) {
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
            workerExecutor.execute(ProductionWorkerExecutor.WorkerRole.DAG_RUN, () -> {
                try {
                    execute(run, running, pipeline);
                } finally {
                    busy.set(false);
                    slots.release();
                }
            });
            return true;
        } catch (RuntimeException e) {
            log.warn("DAG 本地执行器拒绝提交，等待租约恢复: taskId={}", run.taskId(), e);
            return false;
        }
    }

    /** 心跳失败即停止本地执行；终结没落库时再走取消收尾，状态不明不改终态。 */
    private void execute(ProductionRunVo run, HeronRunTask first, IProductionPipeline pipeline) {
        Thread worker = Thread.currentThread();
        var current = new java.util.concurrent.atomic.AtomicReference<>(first);
        ScheduledFuture<?> heartbeat = schedule.repeating("production-dag-worker-heartbeat",
            Duration.ofSeconds(HEARTBEAT_SECONDS), () -> {
            try {
                HeronRunTask task = current.get();
                if (!execution.heartbeat(run.taskId(), run.runToken())
                    || (task != null && !runTasks.heartbeat(task))) {
                    processes.stopAndConfirm(run);
                    worker.interrupt();
                }
            } catch (RuntimeException e) {
                // 心跳写库偶发锁等待/连接异常不应中断正在执行的阶段（freeze 会在事务里下载配图）。
                // 真正丢租约由下一次 false 判定处理，届时仍会 stopAndConfirm 并中断。
                log.warn("DAG 心跳写库失败，跳过本次: taskId={} reason={}", run.taskId(), e.getMessage());
            }
        });

        boolean applied = false;
        HeronRunTask task = first;
        try {
            // 恢复首节点的读库或解析失败也必须关闭心跳，否则已退出的 Worker 会无限续租。
            String priorState = priorState(run, task);
            while (task != null) {
                String nodeKey = task.getNodeKey();
                boolean legacy = "run.pipeline".equals(nodeKey);
                IProductionStageExecutor executor = legacy ? null : stageExecutor(run, task);
                ProductionResultVo result = legacy ? pipeline.execute(run) : stage(executor, run, task, priorState);
                if (legacy || executor.finalizesRun(nodeKey) || runTasks.isTerminal(task.getId())) {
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
                if (!runTasks.succeed(task, result, run.versionId())) {
                    throw new HeronBusinessException(409, "run_task_lease_lost", "阶段节点租约已失效，停止本地推进");
                }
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
            // 本地租约已失效时不再尝试把 Run 标失败：新 Worker 已经接管，旧执行器只能退出。
            applied = "run_task_lease_lost".equals(e.getCode())
                ? false : failWithUsage(run, task, e.getCode(), e.getMessage());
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

    private IProductionPipeline pipeline(ProductionBizType type) {
        String bean = type.pipelineBean();
        if (bean == null) {
            return null;
        }
        try {
            return pipelines.getBean(bean, IProductionPipeline.class);
        } catch (org.springframework.beans.BeansException e) {
            return null;
        }
    }

    /** 按业务类型选阶段执行器；内核不认识具体的线，各线以 {@link IProductionStageExecutor} 接入。 */
    private IProductionStageExecutor stageExecutor(ProductionRunVo run, HeronRunTask task) {
        return stageExecutors.find(run.bizType())
            .orElseThrow(() -> new HeronBusinessException(503, "pipeline_unavailable",
                "阶段执行器未就绪：" + task.getNodeKey()));
    }

    /** 阶段执行：输入口径由执行器声明（单上游 State 或直接上游映射）。 */
    private ProductionResultVo stage(IProductionStageExecutor executor, ProductionRunVo run, HeronRunTask task,
                                     String priorStateJson) {
        String input = executor.needsUpstreamMap() ? runTasks.inputsJson(task.getId()) : priorStateJson;
        try {
            return executor.executeStage(run, task.getNodeKey(), input);
        } catch (org.springframework.beans.BeansException e) {
            throw new HeronBusinessException(503, "pipeline_unavailable", "阶段执行器未就绪：" + task.getNodeKey(), e);
        }
    }

    /**
     * 从直接上游的输出解析本阶段状态。
     *
     * <p>Vibe 每个节点的直接上游只有一个，取它的 {@code output_snapshot} 即可；若图被扩展成
     * 多上游，则把“节点键 → 输出”整体交给阶段适配器，绝不按优先级猜一个最近状态。
     */
    private String priorState(ProductionRunVo run, HeronRunTask current) {
        if (current == null || !runTasks.hasUpstream(current.getId())) {
            // 根节点从 Run 冻结输入自行构造状态，不能把 inputSnapshot 当成阶段 State。
            return null;
        }
        String inputs = runTasks.inputsJson(current.getId());
        if (inputs == null || inputs.isBlank()) {
            return stageCache.priorState(run.taskId(), current.getPriority());
        }
        try {
            tools.jackson.databind.JsonNode node = JSON.readTree(inputs);
            if (node.isObject() && node.size() == 1) {
                return node.properties().iterator().next().getValue().asString();
            }
            return inputs;
        } catch (RuntimeException e) {
            throw new HeronBusinessException(409, "stage_input_invalid", "阶段输入不可读", e);
        }
    }
}
