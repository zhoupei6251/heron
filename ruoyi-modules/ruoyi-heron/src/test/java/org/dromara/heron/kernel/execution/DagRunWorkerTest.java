package org.dromara.heron.kernel.execution;

import org.dromara.heron.api.IProductionExecutionService;
import org.dromara.heron.api.IProductionPipeline;
import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import org.dromara.heron.kernel.run.RunFailureService;
import org.dromara.heron.kernel.schedule.HeronScheduleRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationContext;

import java.util.Optional;
import java.util.concurrent.ScheduledFuture;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DagRunWorkerTest {

    @Test
    void invalidResumeInputStopsHeartbeatAndFailsTheClaimedStage() {
        var run = new ProductionRunVo(10L, ProductionBizType.article_line, 20L, 10L, 2, "lease", "{}", true);
        var task = new HeronRunTask();
        task.setId(30L);
        task.setNodeKey("quality.audit");
        var tasks = mock(IRunTaskService.class);
        when(tasks.nextReady(10L)).thenReturn(task);
        when(tasks.startAttempt(eq(30L), eq(run), anyString())).thenReturn(task);
        when(tasks.hasUpstream(30L)).thenReturn(true);
        when(tasks.inputsJson(30L)).thenReturn("{");
        var pipelines = mock(ApplicationContext.class);
        when(pipelines.getBean("articlePipeline", IProductionPipeline.class)).thenReturn(mock(IProductionPipeline.class));
        var execution = mock(IProductionExecutionService.class);
        when(execution.claim(ProductionBizType.article_line)).thenReturn(Optional.of(run));
        var schedule = mock(HeronScheduleRegistry.class);
        var heartbeat = mock(ScheduledFuture.class);
        doReturn(heartbeat).when(schedule).repeating(anyString(), any(), any());
        var failure = mock(RunFailureService.class);
        when(failure.fail(eq(run), eq(task), any())).thenReturn(true);
        var artifacts = mock(ProductionArtifactService.class);
        var pool = mock(ProductionWorkerExecutor.class);
        var worker = new DagRunWorker(pipelines, null, execution, null, null, null, artifacts, tasks,
            null, failure, null, schedule, pool);

        assertTrue(worker.poll());
        var submitted = ArgumentCaptor.forClass(Runnable.class);
        verify(pool).execute(eq(ProductionWorkerExecutor.WorkerRole.DAG_RUN), submitted.capture());
        submitted.getValue().run();

        verify(heartbeat).cancel(false);
        verify(failure).fail(eq(run), eq(task), argThat(error -> "stage_input_invalid".equals(error.code())));
        verify(artifacts).releaseAttempt(run, true);
    }
}
