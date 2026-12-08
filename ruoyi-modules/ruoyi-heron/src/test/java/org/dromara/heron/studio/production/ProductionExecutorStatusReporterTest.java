package org.dromara.heron.studio.production;

import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 执行器关闭告警：开关关闭时按真实查询计数打出可检索 WARN；开启时不告警、不查库。纯 Mockito。
 */
@DisplayName("生产执行器关闭启动期告警")
class ProductionExecutorStatusReporterTest {

    @Test
    @DisplayName("worker-enabled=false：告警文本含真实待执行计数 N，不允许静默空转")
    void disabledReportsPendingCountFromRealQuery() {
        HeronProductionProperties properties = new HeronProductionProperties();
        properties.setWorkerEnabled(false);
        HeronProductionTaskMapper taskMapper = mock(HeronProductionTaskMapper.class);
        when(taskMapper.countPending()).thenReturn(3L);

        ProductionExecutorStatusReporter reporter = new ProductionExecutorStatusReporter(properties, taskMapper);
        String message = reporter.report();

        assertTrue(reporter.isDisabled());
        assertEquals(3L, reporter.pendingCount());
        assertTrue(message.contains("生产执行器已关闭"));
        assertTrue(message.contains("3 条待执行 Run 不会推进"));
        verify(taskMapper).countPending();
    }

    @Test
    @DisplayName("关闭时计数查询失败：仍打 WARN，不抛异常带崩启动")
    void countQueryFailureDoesNotBreakStartup() {
        HeronProductionProperties properties = new HeronProductionProperties();
        properties.setWorkerEnabled(false);
        HeronProductionTaskMapper taskMapper = mock(HeronProductionTaskMapper.class);
        doThrow(new RuntimeException("task mapper unavailable")).when(taskMapper).countPending();

        ProductionExecutorStatusReporter reporter = new ProductionExecutorStatusReporter(properties, taskMapper);
        String message = reporter.report();

        assertTrue(reporter.isDisabled());
        assertTrue(reporter.isCountQueryFailed());
        assertEquals(0L, reporter.pendingCount());
        assertTrue(message.contains("生产执行器已关闭"));
        assertTrue(message.contains("查询失败"));
    }

    @Test
    @DisplayName("worker-enabled=true：不告警，也不查询待执行计数")
    void enabledReportsNothing() {
        HeronProductionProperties properties = new HeronProductionProperties();
        properties.setWorkerEnabled(true);
        HeronProductionTaskMapper taskMapper = mock(HeronProductionTaskMapper.class);

        ProductionExecutorStatusReporter reporter = new ProductionExecutorStatusReporter(properties, taskMapper);
        String message = reporter.report();

        assertFalse(reporter.isDisabled());
        assertEquals(0L, reporter.pendingCount());
        assertNull(message);
        verify(taskMapper, never()).countPending();
    }
}
