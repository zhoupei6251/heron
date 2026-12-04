package org.dromara.heron.domain.enums;

/**
 * Run 状态：一次生产运行的执行状态，与审核、发布状态分离。
 *
 * <p>M1 阶段 Run 仍由现有任务账本承载，API 层兼容 {@link ProductionStatus}；
 * M2 引入子任务 DAG 后由聚合器计算。
 */
public enum RunStatus {
    /** 已入队，等待执行方领取。 */
    queued,
    /** 执行中。 */
    running,
    /** 等待人工审核，执行已成功。 */
    waiting_review,
    /** 正常完成。 */
    succeeded,
    /** 失败结束。 */
    failed,
    /** 已请求取消，尚未确认退出。 */
    cancelling,
    /** 已确认取消。 */
    cancelled,
    /** 被上游依赖或外部条件阻塞。 */
    blocked
}
