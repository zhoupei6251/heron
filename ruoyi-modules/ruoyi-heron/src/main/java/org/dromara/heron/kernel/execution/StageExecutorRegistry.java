package org.dromara.heron.kernel.execution;

import org.dromara.heron.api.IProductionStageExecutor;
import org.dromara.heron.domain.enums.ProductionBizType;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 业务类型 → 阶段执行器的唯一路由表。
 *
 * <p>构造时校验：同一业务类型只能被一个执行器认领，重叠直接启动失败，不按 bean 顺序静默取第一个。
 * 没有执行器的类型（如 {@link ProductionBizType#music_video}）不进表，执行时由 Worker 按
 * {@code pipeline_unavailable} 拒绝。
 */
public final class StageExecutorRegistry {

    private final Map<ProductionBizType, IProductionStageExecutor> byType = new EnumMap<>(ProductionBizType.class);

    public StageExecutorRegistry(List<? extends IProductionStageExecutor> executors) {
        for (ProductionBizType type : ProductionBizType.values()) {
            for (IProductionStageExecutor executor : executors) {
                if (!executor.supports(type)) {
                    continue;
                }
                IProductionStageExecutor previous = byType.putIfAbsent(type, executor);
                if (previous != null) {
                    throw new IllegalStateException("业务类型 " + type + " 被多个阶段执行器认领："
                        + previous.getClass().getName() + ", " + executor.getClass().getName());
                }
            }
        }
    }

    /**
     * 查找业务类型的阶段执行器。
     *
     * @param type Run 的业务类型
     * @return 执行器；该类型没有接入阶段执行时为空
     */
    public Optional<IProductionStageExecutor> find(ProductionBizType type) {
        return Optional.ofNullable(byType.get(type));
    }
}
