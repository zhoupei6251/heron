package org.dromara.heron.kernel.run;

import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.api.IArtifactCatalogService;
import org.dromara.heron.api.IProductionExecutionService;
import org.dromara.heron.api.IRunTaskService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("Run 终结：Run 与 Task 同事务收口")
class RunCompletionServiceTest {

    private final IProductionExecutionService execution = mock(IProductionExecutionService.class);
    private final IRunTaskService runTasks = mock(IRunTaskService.class);
    private final IArtifactCatalogService catalog = mock(IArtifactCatalogService.class);
    private final RunCompletionService service = new RunCompletionService(execution, runTasks, catalog);

    private final ProductionRunVo run = new ProductionRunVo(1L, ProductionBizType.vibe_video, 2L, 3L,
        1, "run-token", "{}", true);
    private final HeronRunTask task = new HeronRunTask();
    private final ProductionResultVo result = new ProductionResultVo(List.of(), "{}", "{}");

    @Test
    @DisplayName("Run 落库成功时，子任务与产物目录一并写入")
    void writesTaskAndCatalogWhenRunApplied() {
        when(execution.succeed(run, result)).thenReturn(true);
        when(runTasks.succeed(task, result, 3L)).thenReturn(true);

        assertTrue(service.complete(run, task, result));

        verify(runTasks).succeed(task, result, 3L);
        verify(catalog).index(task, 3L, List.of());
    }

    @Test
    @DisplayName("租约已失效时不写子任务，避免 Run/Task 分叉")
    void skipsTaskWhenRunNotApplied() {
        when(execution.succeed(run, result)).thenReturn(false);

        assertFalse(service.complete(run, task, result));

        verify(runTasks, never()).succeed(task, result, 3L);
        verifyNoInteractions(catalog);
    }
}
