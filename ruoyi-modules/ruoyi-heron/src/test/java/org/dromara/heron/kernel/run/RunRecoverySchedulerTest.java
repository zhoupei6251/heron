package org.dromara.heron.kernel.run;

import org.dromara.heron.api.IProductionExecutionService;
import org.dromara.heron.kernel.run.ProductionRecoveryService;
import org.dromara.heron.kernel.schedule.HeronScheduleRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@DisplayName("唯一恢复扫描器")
class RunRecoverySchedulerTest {

    @Test
    @DisplayName("一次 tick 同时处理过期租约与 cancelling 收尾")
    void tickRunsBothRecoveries() {
        IProductionExecutionService execution = mock(IProductionExecutionService.class);
        ProductionRecoveryService recovery = mock(ProductionRecoveryService.class);
        HeronScheduleRegistry schedule = mock(HeronScheduleRegistry.class);
        RunRecoveryScheduler scanner = new RunRecoveryScheduler(execution, recovery, schedule);

        scanner.tick();

        verify(execution).recoverExpired();
        verify(recovery).recoverCancelling();
    }
}
