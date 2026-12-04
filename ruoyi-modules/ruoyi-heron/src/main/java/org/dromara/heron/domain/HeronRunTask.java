package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/**
 * Run 内一个可调度业务节点；M2 首批只有整条 pipeline 一个节点。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_run_task")
public class HeronRunTask extends BaseEntity {

    @TableId private Long id;

    /** 所属 Run（heron_production_task.id）。 */
    private Long runId;

    private Long projectId;

    /** Run 内稳定节点键，如 run.pipeline。 */
    private String nodeKey;

    private String taskType;

    private String executorType;

    private String executorKey;

    private String roleCode;

    /** {@link org.dromara.heron.domain.enums.RunTaskStatus} 的取值。 */
    private String status;

    private String inputSnapshot;

    private String inputHash;

    private String outputSnapshot;

    private String outputHash;

    private Integer attemptCount;

    private Integer maxAttempts;

    private String retryPolicy;

    private LocalDateTime nextRetryAt;

    private Integer priority;

    private String leaseToken;

    private LocalDateTime leaseUntil;

    private LocalDateTime heartbeatAt;

    private String workerId;

    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;

    private String errorCode;

    private String errorReason;
}
