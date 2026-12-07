package org.dromara.heron.kernel.run;

import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.bo.ProductionFailureBo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.api.IProductionExecutionService;
import org.dromara.heron.api.IRunTaskService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("Run 失败：错误码口径与子任务同事务")
class RunFailureServiceTest {

    private final IProductionExecutionService execution = mock(IProductionExecutionService.class);
    private final IRunTaskService runTasks = mock(IRunTaskService.class);
    private final RunFailureService service = new RunFailureService(execution, runTasks);

    private final ProductionRunVo run = new ProductionRunVo(1L, ProductionBizType.vibe_video, 2L, 3L,
        1, "run-token", "{}", true);
    private final HeronRunTask task = new HeronRunTask();

    @Test
    @DisplayName("外部结果未知时，子任务错误码统一为 external_outcome_unknown")
    void mapsExternalUnknownCode() {
        ProductionFailureBo failure = new ProductionFailureBo("model_failed", "opening.render",
            "shot-3", "调用超时", true);
        when(execution.fail(run, failure)).thenReturn(true);
        when(runTasks.fail(task, "external_outcome_unknown", "调用超时")).thenReturn(true);

        assertTrue(service.fail(run, task, failure));

        verify(runTasks).fail(task, "external_outcome_unknown", "调用超时");
    }

    @Test
    @DisplayName("Run 未收口时不写子任务")
    void skipsTaskWhenRunNotApplied() {
        ProductionFailureBo failure = new ProductionFailureBo("model_failed", null, null, "调用超时", false);
        when(execution.fail(run, failure)).thenReturn(false);

        assertFalse(service.fail(run, task, failure));

        verify(runTasks, never()).fail(task, "model_failed", "调用超时");
    }
}
