package org.dromara.heron.service;

import org.dromara.heron.domain.vo.ProductionRunVo;

/**
 * 流水线回报阶段的唯一入口。执行核心的其余能力（领取、心跳、成败）不归流水线，
 * 收成单方法接口也是为了让流水线能在测试里直接构造。
 */
@FunctionalInterface
public interface ProductionStageReporter {

    /** 回报阶段开始与进度；返回 false 表示执行权已失效，流水线应停止。 */
    boolean beginStage(ProductionRunVo run, String stage, int progress);
}
