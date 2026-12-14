package org.dromara.heron.kernel.execution;

import cn.hutool.core.util.IdUtil;
import org.dromara.heron.domain.HeronRunEvent;
import org.dromara.heron.persistence.mapper.HeronRunEventMapper;

import java.time.LocalDateTime;

/** 执行事件落库：自 {@link RunTaskServiceImpl} 原样拆出，供规划、尝试与查询共用。 */
final class RunTaskEvents {
    private final HeronRunEventMapper events;

    RunTaskEvents(HeronRunEventMapper events) {
        this.events = events;
    }

    void record(long runId, Long taskId, String eventType, String payload) {
        HeronRunEvent event = new HeronRunEvent();
        event.setId(IdUtil.getSnowflakeNextId());
        event.setRunId(runId);
        event.setTaskId(taskId);
        event.setEventType(eventType);
        event.setPayload(payload);
        event.setSeq(event.getId());
        event.setOccurredAt(LocalDateTime.now());
        events.insert(event);
    }
}
