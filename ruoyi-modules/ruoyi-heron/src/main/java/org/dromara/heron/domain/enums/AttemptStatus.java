package org.dromara.heron.domain.enums;

/**
 * 子任务单次执行尝试的状态：每次重试新增一条 Attempt，不覆盖历史。
 */
public enum AttemptStatus {
    /** 已领取，尚未开始执行。 */
    claimed,
    /** 执行中。 */
    running,
    /** 成功。 */
    succeeded,
    /** 失败。 */
    failed,
    /** 执行超时。 */
    timed_out,
    /** 进程/Worker 中断。 */
    interrupted,
    /** 外部调用已发出但结果未知；禁止盲目重试。 */
    unknown
}
