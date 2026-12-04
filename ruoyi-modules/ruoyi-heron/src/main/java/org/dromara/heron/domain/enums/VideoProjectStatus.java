package org.dromara.heron.domain.enums;

/**
 * 视频项目状态：面向用户的长期业务状态，不是某次运行的执行状态。
 *
 * <p>项目状态由当前 Run 与审核/发布事实聚合，不允许拿单个 Task 状态直接覆盖。
 */
public enum VideoProjectStatus {
    /** 草稿：项目已创建，尚未发起生产。 */
    draft,
    /** 就绪：可以发起 Run。 */
    ready,
    /** 生产中：存在 queued/running/cancelling 的 Run。 */
    running,
    /** 待审片：Run 已成功产出交付版本，等待人工审核。 */
    review_required,
    /** 已完成：审核通过并交付。 */
    completed,
    /** 已归档：不再作为活动项目展示。 */
    archived;

    /**
     * 活动 Run 状态 → 项目展示状态。
     *
     * <p>成功只代表有待审片的交付版本；失败或取消让项目回到就绪，允许重新发起。
     *
     * @param runStatus Run 执行状态
     * @return 项目状态
     */
    public static VideoProjectStatus fromRunStatus(ProductionStatus runStatus) {
        return switch (runStatus) {
            case queued, running, cancelling -> running;
            case succeeded -> review_required;
            case failed, cancelled -> ready;
        };
    }
}
