package org.dromara.heron.kernel.execution;

import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.RunTaskVo;
import org.dromara.heron.kernel.run.RunPlanRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 入队后规划审计：
 * <ul>
 *   <li>有规划器的线查不到 run_task → 记 ERROR {@code pipeline_plan_missing}，不阻断返回；</li>
 *   <li>有规划器且已有 run_task → 不记 ERROR；</li>
 *   <li>无规划器的 legacy 线不参与审计：不报错、不因缺 run_task 记 ERROR。</li>
 * </ul>
 * 纯 Mockito + 反射注入可选依赖，不起 Spring 上下文、不连数据库。
 */
@DisplayName("pipeline_plan_missing 规划审计")
class ProductionPlanAuditTest {

    private static ProductionServiceImpl service(IRunTaskService runTasks, RunPlanRegistry registry) throws Exception {
        ProductionServiceImpl service = new ProductionServiceImpl(
            null, null, null, null, null, null, null, new HeronProductionProperties());
        inject(service, "runTasks", runTasks);
        inject(service, "planRegistry", registry);
        return service;
    }

    private static void inject(Object target, String field, Object value) throws Exception {
        Field f = ProductionServiceImpl.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }

    @Test
    @DisplayName("有规划器且已有 run_task：不记 ERROR")
    void providerLaneWithTasksClean() throws Exception {
        IRunTaskService runTasks = mock(IRunTaskService.class);
        RunPlanRegistry registry = mock(RunPlanRegistry.class);
        when(registry.supports(ProductionBizType.article_line)).thenReturn(true);
        when(runTasks.queryTasks(anyLong())).thenReturn(List.of(new RunTaskVo()));

        ProductionServiceImpl service = service(runTasks, registry);
        service.auditPlanMissing(ProductionBizType.article_line, 1001L);

        assertEquals(0, service.planMissingSignals());
    }

    @Test
    @DisplayName("有规划器却查不到 run_task：记一条 pipeline_plan_missing")
    void providerLaneWithoutTasksSignalsError() throws Exception {
        IRunTaskService runTasks = mock(IRunTaskService.class);
        RunPlanRegistry registry = mock(RunPlanRegistry.class);
        when(registry.supports(ProductionBizType.article_line)).thenReturn(true);
        when(runTasks.queryTasks(anyLong())).thenReturn(List.of());

        ProductionServiceImpl service = service(runTasks, registry);
        service.auditPlanMissing(ProductionBizType.article_line, 1002L);

        assertEquals(1, service.planMissingSignals());
    }

    @Test
    @DisplayName("legacy 线无规划器：不查 run_task、不记 ERROR、不抛错")
    void legacyLaneSkippedByAudit() throws Exception {
        IRunTaskService runTasks = mock(IRunTaskService.class);
        RunPlanRegistry registry = mock(RunPlanRegistry.class);
        when(registry.supports(ProductionBizType.news_explainer)).thenReturn(false);

        ProductionServiceImpl service = service(runTasks, registry);
        service.auditPlanMissing(ProductionBizType.news_explainer, 1003L);

        assertEquals(0, service.planMissingSignals());
        verify(runTasks, never()).queryTasks(anyLong());
    }

    @Test
    @DisplayName("规划服务/注册表缺失：审计空过，不抛 NPE")
    void optionalDependenciesAbsentNoop() throws Exception {
        ProductionServiceImpl service = service(null, null);
        service.auditPlanMissing(ProductionBizType.vibe_video, 1004L);
        assertEquals(0, service.planMissingSignals());
    }
}
