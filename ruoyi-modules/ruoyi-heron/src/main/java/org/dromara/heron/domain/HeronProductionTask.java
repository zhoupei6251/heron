package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/**
 * 一次用户生成请求的执行账本。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_production_task")
public class HeronProductionTask extends BaseEntity {

    @TableId(value = "id", type = IdType.INPUT)
    private Long id;

    private String bizType;

    /** ARTICLE / VIDEO；区分两套 Project 表中可能重复的 ID。 */
    private String projectType;

    private Long bizId;

    /** 所属视频项目；M1 之后的新 Run 都应非空。 */
    private Long projectId;

    /** 项目内运行序号。 */
    private Integer runNo;

    /** initial / rerun / repair / variation。 */
    private String runKind;

    /** 派生自哪一轮 Run。 */
    private Long parentRunId;

    /** 冻结上下文 heron_production_context.id。 */
    private Long contextId;

    /** DAG schema / planner 版本；M1 固定为 m1-legacy。 */
    private String graphVersion;

    /** 本轮计划摘要。 */
    private String planHash;

    private Long versionId;

    private Long ownerId;

    private Long actorId;

    /** 幂等键：同一请求键重复提交返回同一任务。 */
    private String requestKey;

    /** 请求参数摘要；同一请求键对应不同内容时拒绝提交。 */
    private String requestHash;

    /** 冻结输入摘要。 */
    private String inputHash;

    /** 冻结输入 JSON 原文；完成任务时与版本的 inputSnapshot 比对。 */
    private String inputSnapshot;

    private String status;

    private String stage;

    private Integer progress;

    private Integer attemptNo;

    /** 本次执行令牌：领取时生成，心跳与所有写回都必须对上它。 */
    private String runToken;

    /** 租约到期时间；过期未心跳可被恢复流程接管。 */
    private LocalDateTime leaseUntil;

    private LocalDateTime heartbeatAt;

    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;

    private LocalDateTime cancelRequestedAt;

    private String errorCode;

    private String errorReason;
}
