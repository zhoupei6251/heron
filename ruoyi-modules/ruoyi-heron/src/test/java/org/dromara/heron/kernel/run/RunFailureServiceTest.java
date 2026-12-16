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
    @DisplayName("质量审核终态失败：Run 与 quality.audit 节点同一次收口，错误码原样落库")
    void auditFailureClosesRunAndNodeTogether() {
        ProductionFailureBo failure = new ProductionFailureBo("article_auto_review_rejected", null, null,
            "修复记录 1；事实修复终态 REPAIR_EXHAUSTED", false);
        when(execution.fail(run, failure)).thenReturn(true);
        when(runTasks.fail(task, "article_auto_review_rejected", failure.reason())).thenReturn(true);

        assertTrue(service.fail(run, task, failure));

        verify(execution).fail(run, failure);
        verify(runTasks).fail(task, "article_auto_review_rejected", failure.reason());
    }

    @Test
    @DisplayName("重复失败回调：Run 已是终态时第二次不再写子任务，不覆盖第一次的原因")
    void duplicateFailureCallbackDoesNotOverwriteTheTerminalState() {
        ProductionFailureBo first = new ProductionFailureBo("article_auto_review_rejected", null, null, "第一次", false);
        ProductionFailureBo late = new ProductionFailureBo("production_pipeline_error", null, null, "迟到回调", false);
        when(execution.fail(run, first)).thenReturn(true);
        when(runTasks.fail(task, "article_auto_review_rejected", "第一次")).thenReturn(true);
        when(execution.fail(run, late)).thenReturn(false);

        assertTrue(service.fail(run, task, first));
        assertFalse(service.fail(run, task, late));

        verify(runTasks, never()).fail(task, "production_pipeline_error", "迟到回调");
    }

    @Test
    @DisplayName("节点租约已被别人接管：Run 失败整体回滚，不留下父失败、子运行中的半状态")
    void lostNodeLeaseDoesNotReportTheRunAsClosed() {
        ProductionFailureBo failure = new ProductionFailureBo("article_auto_review_rejected", null, null, "审核未过", false);
        when(execution.fail(run, failure)).thenReturn(true);
        when(runTasks.fail(task, "article_auto_review_rejected", "审核未过")).thenReturn(false);

        assertFalse(service.fail(run, task, failure));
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
