package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/**
 * Run 状态事件；前端首屏取快照后按 seq 增量补事件。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_run_event")
public class HeronRunEvent extends BaseEntity {

    @TableId private Long id;

    private Long runId;

    private Long taskId;

    private String eventType;

    private String payload;

    /** 事件序号，当前用雪花 ID。 */
    private Long seq;

    private LocalDateTime occurredAt;
}
