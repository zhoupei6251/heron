package org.dromara.heron.studio.production;

import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.HeronTaskDependency;
import org.dromara.heron.domain.enums.RunTaskStatus;
import org.dromara.heron.kernel.execution.RunTaskServiceImpl;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronRunEventMapper;
import org.dromara.heron.persistence.mapper.HeronRunTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTaskAttemptMapper;
import org.dromara.heron.persistence.mapper.HeronTaskDependencyMapper;
import org.dromara.heron.kernel.run.RunPlanRegistry;
import org.dromara.heron.kernel.run.RunProjectAccessRouter;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** DAG 就绪判定：只按已完成上游解锁，节点顺序由 priority 决定。 */
class RunTaskServiceNextReadyTest {

    private static final long RUN = 100L;

    @Test
    void firstQueuedTaskWithSatisfiedDependenciesIsReady() {
        var service = service(task(1, VibeStageOrchestrator.BRIEF, RunTaskStatus.queued),
            task(2, VibeStageOrchestrator.EVIDENCE, RunTaskStatus.queued));
        assertEquals(1L, service.nextReady(RUN).getId());
    }

    @Test
    void nextNodeUnlocksOnlyAfterUpstreamSucceeded() {
        var service = service(
            task(1, VibeStageOrchestrator.BRIEF, RunTaskStatus.succeeded),
            task(2, VibeStageOrchestrator.EVIDENCE, RunTaskStatus.queued));
        assertEquals(2L, service.nextReady(RUN).getId());
    }

    @Test
    void failedUpstreamKeepsDownstreamBlocked() {
        var service = service(
            task(1, VibeStageOrchestrator.BRIEF, RunTaskStatus.failed),
            task(2, VibeStageOrchestrator.EVIDENCE, RunTaskStatus.queued));
        assertNull(service.nextReady(RUN));
    }

    private RunTaskServiceImpl service(HeronRunTask... tasks) {
        var runTasks = mock(HeronRunTaskMapper.class);
        var dependencies = mock(HeronTaskDependencyMapper.class);
        when(runTasks.selectByRun(RUN)).thenReturn(List.of(tasks));
        var edges = new java.util.ArrayList<HeronTaskDependency>();
        for (int i = 1; i < tasks.length; i++) {
            var edge = new HeronTaskDependency();
            edge.setRunId(RUN);
            edge.setTaskId(tasks[i].getId());
            edge.setDependsOnTaskId(tasks[i - 1].getId());
            edge.setDependencyType("success");
            edges.add(edge);
        }
        when(dependencies.selectByRun(RUN)).thenReturn(edges);
        return new RunTaskServiceImpl(runTasks, mock(HeronTaskAttemptMapper.class), dependencies,
            mock(HeronRunEventMapper.class), mock(HeronProductionTaskMapper.class),
            mock(RunPlanRegistry.class), mock(RunProjectAccessRouter.class));
    }

    private HeronRunTask task(long id, String nodeKey, RunTaskStatus status) {
        var task = new HeronRunTask();
        task.setId(id);
        task.setRunId(RUN);
        task.setNodeKey(nodeKey);
        task.setStatus(status.name());
        task.setPriority((int) id * 10);
        return task;
    }
}
