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
        runTasks.succeed(task, result, run.versionId());
        catalog.index(task, run.versionId(), result.artifacts());
        metrics.runCompleted(true, null);
        log.info("Run 已成功收口 taskId={} attempt={} artifacts={}", run.taskId(), run.attemptNo(),
            result.artifacts() == null ? 0 : result.artifacts().size());
        return true;
    }
}
