package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/**
 * 子任务每次真实执行的历史；重试新增一行，不覆盖旧尝试。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_task_attempt")
public class HeronTaskAttempt extends BaseEntity {

    @TableId private Long id;

    private Long runId;

    private Long taskId;

    private Integer attemptNo;

    private String leaseToken;

    private String executorType;

    private String executorKey;

    private String provider;

    private String model;

    private String promptVersion;

    private String inputHash;

    private String outputHash;

    /** {@link org.dromara.heron.domain.enums.AttemptStatus} 的取值。 */
    private String status;

    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;

    private Long elapsedMs;

    private String errorCode;

    private String errorReason;

    private String traceId;
}
