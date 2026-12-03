package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronRunEvent;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/** Run 事件展示对象。 */
@Data
@AutoMapper(target = HeronRunEvent.class)
public class RunEventVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private Long runId;
    private Long taskId;
    private String eventType;
    private String payload;
    private Long seq;
    private LocalDateTime occurredAt;
}
