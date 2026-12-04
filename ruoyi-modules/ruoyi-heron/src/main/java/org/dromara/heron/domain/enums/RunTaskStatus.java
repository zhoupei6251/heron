package org.dromara.heron.domain.enums;

/**
 * Run 内子任务状态：M2 调度器唯一依据的状态集合。
 */
public enum RunTaskStatus {
    /** 上游依赖未满足。 */
    blocked,
    /** 依赖已满足，可被调度。 */
    ready,
    /** 已入队。 */
    queued,
    /** 执行中，持有租约。 */
    running,
    /** 等待延迟重试。 */
    retry_wait,
    /** 成功完成。 */
    succeeded,
    /** 明确失败。 */
    failed,
    /** 因上游失败或分支裁剪跳过。 */
    skipped,
    /** 已请求取消，尚未确认退出。 */
    cancelling,
    /** 已确认取消。 */
    cancelled
}
