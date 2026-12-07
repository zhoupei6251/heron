package org.dromara.heron.kernel.run;

import org.dromara.heron.api.IArtifactCatalogService;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.api.IProductionExecutionService;
import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.observability.RunMetrics;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * Run 终结的唯一入口：把 Run、子任务、产物目录放进同一个事务。
 *
 * <p>为什么不跟 {@code DagRunWorker} 里分开写：Run=succeeded 与 Task=running 的分叉一旦出现，
 * 重试图和 UI 都会自相矛盾。这里让 {@link IProductionExecutionService#succeed} 与
 * {@link IRunTaskService#succeed} 共用外层事务，任一失败整体回滚。
 */
@Slf4j
@Service
public class RunCompletionService {

    private final IProductionExecutionService execution;
    private final IRunTaskService runTasks;
    private final IArtifactCatalogService catalog;
    private final RunMetrics metrics;

    /** 兼容单测与显式装配：不导出指标。 */
    public RunCompletionService(IProductionExecutionService execution, IRunTaskService runTasks,
                                IArtifactCatalogService catalog) {
        this(execution, runTasks, catalog, RunMetrics.noop());
    }

    @Autowired
    public RunCompletionService(IProductionExecutionService execution, IRunTaskService runTasks,
                                IArtifactCatalogService catalog, RunMetrics metrics) {
        this.execution = execution;
        this.runTasks = runTasks;
        this.catalog = catalog;
        this.metrics = metrics;
    }

    /**
     * 收口一条 Run。
     *
     * <p>子任务写回被拒（租约已失效）时，不能保留“Run 已成功、Task 仍在运行”的分叉：
     * 标记当前事务回滚并返回 false，调用方按执行权失效处理，不再改终态。
     *
     * @return true 表示 Run 已成功落库；false 表示租约已失效或状态已变化，调用方不应再改终态
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean complete(ProductionRunVo run, HeronRunTask task, ProductionResultVo result) {
        boolean applied = execution.succeed(run, result);
        if (!applied) {
            log.warn("Run 收口失败：租约已失效或状态已变化 taskId={} attempt={}", run.taskId(), run.attemptNo());
            metrics.runCompleted(false, "lease_lost");
            return false;
        }
        if (!runTasks.succeed(task, result, run.versionId())) {
            log.warn("Run 收口失败：阶段节点租约已失效或状态已变化 taskId={} node={}",
                run.taskId(), task.getNodeKey());
            // 同一个事务里已经写了 Run 成功，必须整体回滚，避免留下无子任务的成功 Run。
            markRollbackOnly();
            metrics.runCompleted(false, "task_lease_lost");
            return false;
        }
        // 产物登记失败会抛异常，与上面的 Run/Task 成功一起回滚。
        catalog.index(task, run.versionId(), result.artifacts());
        metrics.runCompleted(true, null);
        // 有效出片计数：有效出片率分子（与 submit 处的 started 成对）。
        metrics.vibeRunOutcome(run.bizType() == null ? "unknown" : run.bizType().name(), "effective");
        log.info("Run 已成功收口 taskId={} attempt={} node={} artifacts={}", run.taskId(), run.attemptNo(),
            task.getNodeKey(), result.artifacts() == null ? 0 : result.artifacts().size());
        return true;
    }

    /** 单测可能直接调用本服务而没有事务切面；此时只记录，不制造二次异常。 */
    private static void markRollbackOnly() {
        try {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        } catch (org.springframework.transaction.NoTransactionException e) {
            log.debug("无活动事务，跳过 rollback-only 标记");
        }
    }
}
