package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronRunTask;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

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
