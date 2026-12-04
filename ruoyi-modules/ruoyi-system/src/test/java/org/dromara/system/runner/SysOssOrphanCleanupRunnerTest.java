package org.dromara.system.runner;

import org.dromara.system.config.SysOssCleanupProperties;
import org.dromara.system.service.ISysOssCleanupService;
import org.dromara.system.service.ISysOssCleanupService.CleanupReport;
import org.junit.jupiter.api.Test;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SysOssOrphanCleanupRunnerTest {

    private final ISysOssCleanupService service = mock(ISysOssCleanupService.class);
    private final ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
    private final SysOssCleanupProperties properties = new SysOssCleanupProperties();

    @Test
    void disabledRunnerDoesNotScheduleOrRun() {
        properties.setEnabled(false);
        SysOssOrphanCleanupRunner runner = runner();

        runner.start();
        runner.tick();

        verifyNoInteractions(service);
        verify(scheduler, never()).scheduleWithFixedDelay(any(), anyLong(), anyLong(), any(TimeUnit.class));
    }

    @Test
    void enabledRunnerSchedulesAtConfiguredInterval() {
        properties.setEnabled(true);
        properties.setInitialDelayMinutes(5);
        properties.setIntervalHours(2);
        when(service.runOnce()).thenReturn(CleanupReport.skipped(0));
        SysOssOrphanCleanupRunner runner = runner();

        runner.start();
        runner.tick();

        verify(scheduler).scheduleWithFixedDelay(any(), eq(5L), eq(120L), eq(TimeUnit.MINUTES));
        verify(service).runOnce();
    }

    @Test
    void serviceFailureDoesNotBreakTheSchedule() {
        properties.setEnabled(true);
        doThrow(new IllegalStateException("boom")).when(service).runOnce();
        SysOssOrphanCleanupRunner runner = runner();

        assertDoesNotThrow(runner::tick);
    }

    private SysOssOrphanCleanupRunner runner() {
        return new SysOssOrphanCleanupRunner(service, properties, scheduler);
    }
}
