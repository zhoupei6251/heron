package org.dromara.heron.kernel.execution;

import org.dromara.heron.api.IProductionExecutionService;
import org.dromara.heron.api.IProductionPipeline;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 两条执行器的领取边界：DAG 开启后 legacy Runner 不再抢 DAG 队列，避免同一 Run 被两处领取。
 * 真正的单winner 由领取 SQL 的条件更新（status='queued' CAS）保证，属 mysql 分组用例；
 * 这里纯 Mockito 验证两条执行器在车道上不重叠。
 */
@DisplayName("Runner 领取边界与唯一性")
class ProductionRunnerOwnershipTest {

    private static ProductionRunner runner(boolean dagEnabled, IProductionExecutionService execution) {
        ApplicationContext pipelines = mock(ApplicationContext.class);
        when(pipelines.getBean(anyString(), eq(IProductionPipeline.class)))
            .thenReturn(mock(IProductionPipeline.class));
        return new ProductionRunner(pipelines, execution, null, null, null, null,
            null, dagEnabled, ProductionWorkerExecutor.defaultPlatform());
    }

    @Test
    @DisplayName("DAG 开启后 legacy Runner 跳过 vibe_video，不与 DagRunWorker 抢同一条队列")
    void legacyRunnerSkipsDagOwnedVibeLane() {
        IProductionExecutionService execution = mock(IProductionExecutionService.class);
        ProductionRunner legacy = runner(true, execution);

        assertFalse(legacy.poll(ProductionBizType.vibe_video));
        verify(execution, never()).claim(eq(ProductionBizType.vibe_video));
    }

    @Test
    @DisplayName("DAG 开启后 legacy Runner 也跳过 article_line，六阶段 Run 只能由 DagRunWorker 领取")
    void legacyRunnerSkipsDagOwnedArticleLane() {
        IProductionExecutionService execution = mock(IProductionExecutionService.class);
        ProductionRunner legacy = runner(true, execution);

        assertFalse(legacy.poll(ProductionBizType.article_line));
        verify(execution, never()).claim(eq(ProductionBizType.article_line));
    }

    @Test
    @DisplayName("legacy 车道仍由 legacy Runner 领取；无任务时返回 false 不重复领取")
    void legacyRunnerStillClaimsLegacyLaneWhenEmpty() {
        IProductionExecutionService execution = mock(IProductionExecutionService.class);
        when(execution.claim(ProductionBizType.news_explainer)).thenReturn(Optional.empty());
        ProductionRunner legacy = runner(false, execution);

        assertFalse(legacy.poll(ProductionBizType.news_explainer));
        verify(execution).claim(eq(ProductionBizType.news_explainer));
    }
}
