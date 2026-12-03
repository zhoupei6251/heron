package org.dromara.heron.service.impl.shared.production;

import lombok.RequiredArgsConstructor;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.service.IArtifactCatalogService;
import org.dromara.heron.service.IProductionExecutionService;
import org.dromara.heron.service.IRunTaskService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Run 终结的唯一入口：把 Run、子任务、产物目录放进同一个事务。
 *
 * <p>为什么不跟 {@link DagRunWorker} 里分开写：Run=succeeded 与 Task=running 的分叉一旦出现，
 * 重试图和 UI 都会自相矛盾。这里让 {@link IProductionExecutionService#succeed} 与
 * {@link IRunTaskService#succeed} 共用外层事务，任一失败整体回滚。
 */
@Service
@RequiredArgsConstructor
public class RunCompletionService {

    private final IProductionExecutionService execution;
    private final IRunTaskService runTasks;
    private final IArtifactCatalogService catalog;

    /**
     * 收口一条 Run。
     *
     * @return true 表示 Run 已成功落库；false 表示租约已失效或状态已变化，调用方不应再改终态
     */
    @Transactional(rollbackFor = Exception.class)
    public boolean complete(ProductionRunVo run, HeronRunTask task, ProductionResultVo result) {
        boolean applied = execution.succeed(run, result);
        if (!applied) {
            return false;
        }
        runTasks.succeed(task, result, run.versionId());
        catalog.index(task, run.versionId(), result.artifacts());
        return true;
    }
}
