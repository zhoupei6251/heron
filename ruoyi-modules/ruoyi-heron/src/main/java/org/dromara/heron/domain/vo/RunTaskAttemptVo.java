package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronTaskAttempt;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/** 子任务单次尝试展示对象。 */
@Data
@AutoMapper(target = HeronTaskAttempt.class)
public class RunTaskAttemptVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long taskId;
    private Integer attemptNo;
    private String executorType;
    private String executorKey;
    private String provider;
    private String model;
    private String promptVersion;
    private String inputHash;
    private String outputHash;
    private String status;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private Long elapsedMs;
    private String errorCode;
    private String errorReason;
    private String traceId;
}
