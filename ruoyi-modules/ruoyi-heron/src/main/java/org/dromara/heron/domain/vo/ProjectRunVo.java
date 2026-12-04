package org.dromara.heron.domain.vo;

import org.dromara.heron.domain.HeronProductionTask;

import java.time.LocalDateTime;

/**
 * 项目内一次 Run 的展示凭据。
 *
 * @param runId       生产任务 ID，即 Run ID
 * @param projectId   所属项目
 * @param workId      Run 挂载的现有作品 ID（M1 桥接）
 * @param versionId   预留的交付版本
 * @param runNo       项目内运行序号
 * @param runKind     initial/rerun/repair/variation
 * @param parentRunId 派生来源；首次为空
 * @param status      {@link org.dromara.heron.domain.enums.ProductionStatus} 的取值
 * @param stage       当前阶段
 * @param progress    进度，0-100
 * @param attemptNo   已尝试次数
 * @param startedAt   开始时间
 * @param finishedAt  结束时间
 * @param errorCode   失败码
 * @param errorReason 失败原因
 * @param createTime  创建时间
 */
public record ProjectRunVo(long runId, long projectId, long workId, Long versionId, Integer runNo,
                           String runKind, Long parentRunId, String status, String stage, Integer progress,
                           Integer attemptNo, LocalDateTime startedAt, LocalDateTime finishedAt,
                           String errorCode, String errorReason, LocalDateTime createTime) {

    /**
     * 从生产任务映射 Run 视图；只暴露项目页需要的字段。
     *
     * @param task 生产任务
     * @return Run 视图
     */
    public static ProjectRunVo from(HeronProductionTask task) {
        return new ProjectRunVo(task.getId(), task.getProjectId() == null ? 0 : task.getProjectId(),
            task.getBizId(), task.getVersionId(), task.getRunNo(), task.getRunKind(), task.getParentRunId(),
            task.getStatus(), task.getStage(), task.getProgress(), task.getAttemptNo(),
            task.getStartedAt(), task.getFinishedAt(), task.getErrorCode(), task.getErrorReason(),
            task.getCreateTime());
    }
}
