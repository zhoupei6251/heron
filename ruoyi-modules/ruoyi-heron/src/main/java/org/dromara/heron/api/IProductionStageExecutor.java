package org.dromara.heron.api;

import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;

/**
 * DAG 阶段执行器：每条业务线一个实现，执行内核按 {@link ProductionBizType} 选择，不认识具体的线。
 */
public interface IProductionStageExecutor {

    /**
     * 是否负责该业务类型的阶段节点。
     *
     * @param bizType Run 的业务类型
     * @return 负责则为 true
     */
    boolean supports(ProductionBizType bizType);

    /**
     * 节点输入口径。
     *
     * @return true 交给执行器“直接上游键 → 输出”的完整映射；false 交给单上游 State（根节点为 null）
     */
    boolean needsUpstreamMap();

    /**
     * 执行一个阶段节点。
     *
     * @param run       当前 Run
     * @param nodeKey   节点键
     * @param inputJson 按 {@link #needsUpstreamMap()} 口径准备的输入
     * @return 阶段结果
     */
    ProductionResultVo executeStage(ProductionRunVo run, String nodeKey, String inputJson);

    /**
     * 该节点完成后是否直接终结 Run；图自身的终止节点由 RunTask 判定，不必在这里声明。
     *
     * @param nodeKey 节点键
     * @return 终结节点则为 true
     */
    default boolean finalizesRun(String nodeKey) {
        return false;
    }
}
