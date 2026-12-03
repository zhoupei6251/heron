package org.dromara.heron.service.impl.shared.production;

import lombok.RequiredArgsConstructor;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.bo.ProductionFailureBo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.service.IProductionExecutionService;
import org.dromara.heron.service.IRunTaskService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Run 失败的唯一入口：Run 与当前子任务同事务收口。
 *
 * <p>外部结果未知时，落库错误码统一为 {@code external_outcome_unknown}，与
 * {@link IProductionExecutionService#fail} 的口径保持一致。
 */
@Service
@RequiredArgsConstructor
public class RunFailureService {

    private static final String EXTERNAL_UNKNOWN = "external_outcome_unknown";

    private final IProductionExecutionService execution;
    private final IRunTaskService runTasks;

    @Transactional(rollbackFor = Exception.class)
    public boolean fail(ProductionRunVo run, HeronRunTask task, ProductionFailureBo failure) {
        boolean applied = execution.fail(run, failure);
        if (!applied) {
            return false;
        }
        if (task != null) {
            String code = failure.externalOutcomeUnknown() ? EXTERNAL_UNKNOWN : failure.code();
            runTasks.fail(task, code, failure.reason());
        }
        return true;
    }
}
