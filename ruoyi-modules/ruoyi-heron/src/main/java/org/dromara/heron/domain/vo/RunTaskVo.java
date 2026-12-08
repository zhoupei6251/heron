package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronRunTask;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/** Run 子任务展示对象。 */
@Data
@AutoMapper(target = HeronRunTask.class)
public class RunTaskVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long runId;
    private Long projectId;
    private String nodeKey;
    /** 后端执行计划下发的中文阶段名；旧图或未知节点为空。 */
    private String nodeLabel;
    /** 后端执行计划下发的阶段职责说明。 */
    private String nodeDescription;
    /** 在冻结计划中的顺序，从 1 开始；无计划时为 null。 */
    private Integer sequence;
    /** 直接上游节点键，供前端画依赖关系。 */
    private List<String> dependsOn;
    private String taskType;
    private String executorType;
    private String executorKey;
    private String roleCode;
    private String status;
    private String inputSnapshot;
    private String inputHash;
    private String outputSnapshot;
    private String outputHash;
    private Integer attemptCount;
    private Integer maxAttempts;
    private LocalDateTime nextRetryAt;
    private Integer priority;
    private String workerId;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private String errorCode;
    private String errorReason;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;

    /** 失败且输入未变、尝试未超限时为 true。 */
    private Boolean retryable;
}
