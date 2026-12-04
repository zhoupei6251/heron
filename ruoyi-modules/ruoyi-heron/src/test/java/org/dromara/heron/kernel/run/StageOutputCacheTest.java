package org.dromara.heron.kernel.run;

import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.domain.enums.RunTaskStatus;
import org.dromara.heron.domain.vo.RunTaskVo;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StageOutputCacheTest {

    private final IRunTaskService runTasks = mock(IRunTaskService.class);

    @Test
    void returnsNearestSucceededUpstreamSnapshot() {
        when(runTasks.queryTasks(7L)).thenReturn(List.of(
            task(1, RunTaskStatus.succeeded, "one"),
            task(2, RunTaskStatus.failed, "failed"),
            task(3, RunTaskStatus.succeeded, "three"),
            task(4, RunTaskStatus.succeeded, "current")));

        assertThat(new StageOutputCache(runTasks).priorState(7L, 4)).isEqualTo("three");
    }

    @Test
    void returnsNullWhenNoUpstreamSucceeded() {
        when(runTasks.queryTasks(7L)).thenReturn(List.of(task(1, RunTaskStatus.failed, "failed")));

        assertThat(new StageOutputCache(runTasks).priorState(7L, 2)).isNull();
        assertThat(new StageOutputCache(runTasks).priorState(7L, null)).isNull();
    }

    private static RunTaskVo task(int priority, RunTaskStatus status, String output) {
        RunTaskVo task = new RunTaskVo();
        task.setPriority(priority);
        task.setStatus(status.name());
        task.setOutputSnapshot(output);
        return task;
    }
}
