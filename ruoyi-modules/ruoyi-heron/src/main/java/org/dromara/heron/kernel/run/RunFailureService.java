package org.dromara.heron.kernel.run;

import org.dromara.heron.api.IProductionExecutionService;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.bo.ProductionFailureBo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.observability.RunMetrics;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Run 失败的唯一入口：Run 与当前子任务同事务收口。
 *
 * <p>外部结果未知时，落库错误码统一为 {@code external_outcome_unknown}，与
 * {@link IProductionExecutionService#fail} 的口径保持一致。
 */
@Slf4j
@Service
public class RunFailureService {

    private static final String EXTERNAL_UNKNOWN = "external_outcome_unknown";

    private final IProductionExecutionService execution;
    private final IRunTaskService runTasks;
    private final RunMetrics metrics;

    /** 兼容单测与显式装配：不导出指标。 */
    public RunFailureService(IProductionExecutionService execution, IRunTaskService runTasks) {
        this(execution, runTasks, RunMetrics.noop());
    }

    @Autowired
    public RunFailureService(IProductionExecutionService execution, IRunTaskService runTasks, RunMetrics metrics) {
        this.execution = execution;
        this.runTasks = runTasks;
        this.metrics = metrics;
    }

    @Transactional(rollbackFor = Exception.class)
    public boolean fail(ProductionRunVo run, HeronRunTask task, ProductionFailureBo failure) {
        boolean applied = execution.fail(run, failure);
        if (!applied) {
            log.warn("Run 失败收口未生效：租约已失效 taskId={} attempt={} code={}",
                run.taskId(), run.attemptNo(), failure.code());
            metrics.runCompleted(false, "lease_lost");
            return false;
        }
        String code = failure.externalOutcomeUnknown() ? EXTERNAL_UNKNOWN : failure.code();
        if (task != null && !runTasks.fail(task, code, failure.reason())) {
            log.warn("Run 失败收口时子任务写回被拒：阶段租约已失效 taskId={} node={}",
                run.taskId(), task.getNodeKey());
            // Run 已失败但子任务仍属别的租约：整体回滚，让新持有者按自己的状态收口。
            markRollbackOnly();
            metrics.runCompleted(false, "task_lease_lost");
            return false;
        }
        metrics.runCompleted(false, code);
        log.warn("Run 已失败收口 taskId={} attempt={} code={} reason={}",
            run.taskId(), run.attemptNo(), code, failure.reason());
        return true;
    }

    /** 单测可能直接调用本服务而没有事务切面；此时只记录，不制造二次异常。 */
    private static void markRollbackOnly() {
        try {
            org.springframework.transaction.interceptor.TransactionAspectSupport
                .currentTransactionStatus().setRollbackOnly();
        } catch (org.springframework.transaction.NoTransactionException e) {
            log.debug("无活动事务，跳过 rollback-only 标记");
        }
    }
}
