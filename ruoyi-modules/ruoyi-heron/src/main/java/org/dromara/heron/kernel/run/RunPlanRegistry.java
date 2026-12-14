package org.dromara.heron.kernel.run;

import org.dromara.heron.api.contract.RunPlan;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 业务线到执行计划的唯一分派点。
 *
 * <p>没有规划器就拒绝新 Run，而不是悄悄生成空任务或猜测一套节点。
 */
@Component
public class RunPlanRegistry {

    private final Map<ProductionBizType, RunPlanProvider> providers = new EnumMap<>(ProductionBizType.class);

    public RunPlanRegistry(List<RunPlanProvider> providers) {
        for (RunPlanProvider provider : providers) {
            RunPlanProvider previous = this.providers.put(provider.bizType(), provider);
            if (previous != null) {
                throw new IllegalStateException("重复的 RunPlanProvider: " + provider.bizType());
            }
        }
    }

    /**
     * 为 Run 选择计划；已有 graphVersion 的 Run 仍由对应规划器按该版本重建，版本不匹配则拒绝。
     *
     * @param run 生产任务
     * @return 执行计划；该业务线不按 DAG 执行时返回 null
     */
    public RunPlan plan(HeronProductionTask run) {
        ProductionBizType type;
        try {
            type = ProductionBizType.valueOf(run.getBizType());
        } catch (RuntimeException e) {
            throw new HeronBusinessException(409, "run_biz_type_unknown", "未知业务线：" + run.getBizType());
        }
        RunPlanProvider provider = providers.get(type);
        if (provider == null) {
            return null;
        }
        RunPlan plan = provider.plan(new RunPlanningContext(run.getId(), run.getProjectId(), type.name(),
            run.getGraphVersion(), run.getInputSnapshot(), run.getInputHash()));
        if (plan == null || plan.nodes().isEmpty()) {
            throw new HeronBusinessException(503, "run_plan_empty", "业务线没有可执行的阶段计划：" + type);
        }
        return plan;
    }

    /**
     * @param type 业务线
     * @return 是否注册了规划器
     */
    public boolean supports(ProductionBizType type) {
        return providers.containsKey(type);
    }
}
