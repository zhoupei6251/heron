package org.dromara.heron.domain.enums;

/**
 * 生产任务执行状态，业务审核状态不在此建模。
 */
public enum ProductionStatus {
    /** 已入队，等待执行方领取。 */
    queued,
    /** 执行中（持租约）。 */
    running,
    /** 已请求取消，执行方尚未确认退出；此时不能当终态展示，也不能允许重跑。 */
    cancelling,
    /** 正常完成。 */
    succeeded,
    /** 失败结束。 */
    failed,
    /** 执行方已确认退出，取消完成。 */
    cancelled
}
