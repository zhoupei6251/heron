package org.dromara.heron.service;

import org.dromara.heron.domain.vo.ProductionRunVo;

/**
 * 流水线声明崩溃后能否从检查点继续；未实现或不确认时恢复只终结、不重排。
 */
public interface IProductionRecoveryPolicy {

    /** 能否从检查点继续；返回 false 时恢复流程只终结任务，不重排。 */
    boolean canResume(ProductionRunVo run);
}
