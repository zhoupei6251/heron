package org.dromara.heron.api;

import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.bo.ProductionFailureBo;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;

import java.util.Optional;

/**
 * 生产任务的执行权契约：领取、租约心跳、阶段回执、终态收口与过期回收。
 *
 * <p>所有状态迁移都用 {@code runToken + attemptNo} 校验归属；返回 {@code false} 表示执行权已失效
 * （被回收、取消或他人接手），调用方应停止本次执行——这不是业务失败。
 */
public interface IProductionExecutionService {

    /**
     * 领取指定生产线队首的排队任务并置为 running。
     *
     * <p>同一条线同一时刻只允许一个执行中任务；已有执行中任务、队列为空或领取时状态被抢改时返回空。
     *
     * @param type 生产线类型
     * @return 本次执行的归属快照（含 runToken 与 attemptNo），没有可领任务时为空
     */
    Optional<ProductionRunVo> claim(ProductionBizType type);

    /**
     * 续租执行权（租约 60 秒）。
     *
     * @return 任务仍属于该 runToken 且处于 running 时为 true
     */
    boolean heartbeat(long taskId, String runToken);

    /**
     * 记录阶段开始与进度，并写入阶段回执。
     *
     * @param progress 进度百分比，取值 0-99
     * @return 执行权已失效时为 false
     * @throws org.dromara.heron.domain.HeronBusinessException 阶段参数非法（400）、阶段重复（409）
     *         或单次 run 超出成本上限（409）
     */
    boolean beginStage(ProductionRunVo run, String stage, int progress);

    /**
     * 校验并登记产物后把任务收口为 succeeded。
     *
     * @return 任务不属于该 run 时为 false
     * @throws org.dromara.heron.domain.HeronBusinessException 结果不完整或产物校验失败（400）、
     *         执行归属或任务状态已变化（409）
     */
    boolean succeed(ProductionRunVo run, ProductionResultVo result);

    /**
     * 把任务收口为 failed，并写入 error_code / error_reason。
     *
     * <p>{@code failure.externalOutcomeUnknown()} 为 true 时强制记为 {@code external_outcome_unknown}；
     * 失败阶段可定位时同步关闭对应阶段回执。
     *
     * @return 任务不属于该 run 时为 false
     */
    boolean fail(ProductionRunVo run, ProductionFailureBo failure);

    /**
     * 收口取消：仅当任务处于 cancelling 且执行已停止（{@code stopped=true}）时生效。
     *
     * <p>外部结果未知时按 failed 收口，否则记 cancelled。
     *
     * @return 任务不匹配或执行未停止时为 false
     */
    boolean finishCancellation(ProductionRunVo run, boolean stopped, boolean externalUnknown);

    /**
     * 把过期回收的 cancelling 任务（没有取消请求）退回 queued，供下一次 attempt 重跑。
     *
     * @return 状态不匹配或变更冲突时为 false
     */
    boolean requeueRecovered(ProductionRunVo run);

    /**
     * 把过期回收的 cancelling 任务直接判定为 failed，并释放业务对象锁。
     *
     * @return 状态不匹配或变更冲突时为 false
     */
    boolean abandonRecovered(ProductionRunVo run, String errorCode, String errorReason);

    /**
     * 扫描租约过期的 running 任务并转入 cancelling，交由恢复流程处理。
     *
     * <p>单条回收失败只记 warn，不阻断其余任务。
     */
    void recoverExpired();
}
