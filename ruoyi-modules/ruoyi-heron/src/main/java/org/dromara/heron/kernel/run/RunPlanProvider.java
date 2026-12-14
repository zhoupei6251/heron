package org.dromara.heron.kernel.run;

import org.dromara.heron.api.contract.RunPlan;
import org.dromara.heron.domain.enums.ProductionBizType;

/**
 * 按业务线提供执行计划；新增业务线只增加实现，不改调度内核。
 */
public interface RunPlanProvider {

    /**
     * @return 该规划器负责的业务线
     */
    ProductionBizType bizType();

    /**
     * 根据冻结上下文生成执行计划。
     *
     * @param context 冻结上下文
     * @return 不可变计划
     */
    RunPlan plan(RunPlanningContext context);
}
