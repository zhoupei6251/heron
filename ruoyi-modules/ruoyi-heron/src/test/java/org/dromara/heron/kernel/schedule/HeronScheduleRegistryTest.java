package org.dromara.heron.kernel.schedule;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.ZoneId;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("定时任务注册表：注册、留痕与异常兜底")
class HeronScheduleRegistryTest {

    private static HeronScheduleRegistry registry(ScheduledExecutorService scheduler,
                                                  HeronScheduleProperties properties) {
        when(scheduler.scheduleWithFixedDelay(any(), anyLong(), anyLong(), any()))
            .thenReturn(mock(ScheduledFuture.class));
        when(scheduler.scheduleAtFixedRate(any(), anyLong(), anyLong(), any()))
            .thenReturn(mock(ScheduledFuture.class));
        return new HeronScheduleRegistry(scheduler, properties);
    }

    @Test
    @DisplayName("固定延时任务按名字与间隔进线程池，并出现在清单里")
    void fixedDelayRegistersAndAppearsInCatalog() {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        HeronScheduleRegistry registry = registry(scheduler, new HeronScheduleProperties());

        registry.fixedDelay("news-source-collect", Duration.ofSeconds(30), () -> { });

        verify(scheduler).scheduleWithFixedDelay(any(), eq(30_000L), eq(30_000L), eq(TimeUnit.MILLISECONDS));
        HeronScheduleRegistry.TaskInfo info = registry.snapshot().getFirst();
        assertEquals("news-source-collect", info.name());
        assertEquals(HeronScheduleRegistry.Mode.FIXED_DELAY, info.mode());
        assertTrue(info.active());
        assertEquals("", info.note());
    }

    @Test
    @DisplayName("任务体抛异常只记日志，不把异常抛给调度线程")
    void guardSwallowsTaskFailure() {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        HeronScheduleRegistry registry = registry(scheduler, new HeronScheduleProperties());
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        registry.fixedDelay("run-recovery", Duration.ZERO, Duration.ofSeconds(5),
            () -> {
                throw new IllegalStateException("db down");
            });

        verify(scheduler).scheduleWithFixedDelay(task.capture(), eq(0L), eq(5_000L), eq(TimeUnit.MILLISECONDS));

        assertDoesNotThrow(() -> task.getValue().run());
    }

    @Test
    @DisplayName("配置可以覆盖默认间隔")
    void configOverridesDefaultInterval() {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        HeronScheduleProperties properties = new HeronScheduleProperties();
        HeronScheduleProperties.Task task = new HeronScheduleProperties.Task();
        task.setInterval(Duration.ofSeconds(90));
        properties.getTasks().put("trend-collect", task);
        HeronScheduleRegistry registry = registry(scheduler, properties);

        registry.fixedDelay("trend-collect", Duration.ofSeconds(30), () -> { });

        verify(scheduler).scheduleWithFixedDelay(any(), eq(90_000L), eq(90_000L), eq(TimeUnit.MILLISECONDS));
    }

    @Test
    @DisplayName("总开关关闭时一个任务都不注册，清单里写明原因")
    void masterSwitchDisablesEveryTask() {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        HeronScheduleProperties properties = new HeronScheduleProperties();
        properties.setEnabled(false);
        HeronScheduleRegistry registry = registry(scheduler, properties);

        registry.fixedDelay("production-worker", Duration.ofSeconds(5), () -> { });

        verify(scheduler, never()).scheduleWithFixedDelay(any(), anyLong(), anyLong(), any());
        HeronScheduleRegistry.TaskInfo info = registry.snapshot().getFirst();
        assertFalse(info.active());
        assertEquals("heron.schedule.enabled=false", info.note());
    }

    @Test
    @DisplayName("单任务关闭只停这一条")
    void perTaskSwitchDisablesOnlyThatTask() {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        HeronScheduleProperties properties = new HeronScheduleProperties();
        HeronScheduleProperties.Task task = new HeronScheduleProperties.Task();
        task.setEnabled(false);
        properties.getTasks().put("quality-repair", task);
        HeronScheduleRegistry registry = registry(scheduler, properties);

        registry.fixedDelay("quality-repair", Duration.ofSeconds(120), () -> { });
        registry.fixedDelay("run-recovery", Duration.ZERO, Duration.ofSeconds(5), () -> { });

        verify(scheduler).scheduleWithFixedDelay(any(), eq(0L), eq(5_000L), eq(TimeUnit.MILLISECONDS));
        assertTrue(registry.snapshot().stream()
            .filter(info -> info.name().equals("quality-repair"))
            .noneMatch(HeronScheduleRegistry.TaskInfo::active));
    }

    @Test
    @DisplayName("cron 为 \"-\" 时不注册，只留一行未注册记录")
    void blankCronIsNotRegistered() {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        HeronScheduleRegistry registry = registry(scheduler, new HeronScheduleProperties());

        registry.cron("article-auto", "-", ZoneId.of("Asia/Shanghai"), () -> { });

        verify(scheduler, never()).scheduleWithFixedDelay(any(), anyLong(), anyLong(), any());
        HeronScheduleRegistry.TaskInfo info = registry.snapshot().getFirst();
        assertEquals(HeronScheduleRegistry.Mode.CRON, info.mode());
        assertFalse(info.active());
    }

    @Test
    @DisplayName("cron 非法时不注册，不让启动失败")
    void invalidCronIsNotRegistered() {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        HeronScheduleRegistry registry = registry(scheduler, new HeronScheduleProperties());

        assertDoesNotThrow(() -> registry.cron("article-auto", "not-a-cron", ZoneId.of("Asia/Shanghai"), () -> { }));

        assertFalse(registry.snapshot().getFirst().active());
    }

    @Test
    @DisplayName("合法 cron 注册为 CRON 类型并带上时区")
    void validCronIsRegistered() {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        HeronScheduleRegistry registry = registry(scheduler, new HeronScheduleProperties());

        registry.cron("article-auto", "0 10 * * * *", ZoneId.of("Asia/Shanghai"), () -> { });

        HeronScheduleRegistry.TaskInfo info = registry.snapshot().getFirst();
        assertTrue(info.active());
        assertEquals(HeronScheduleRegistry.Mode.CRON, info.mode());
        assertTrue(info.schedule().contains("Asia/Shanghai"));
    }

    @Test
    @DisplayName("运行期心跳不进启动清单")
    void repeatingDoesNotPolluteCatalog() {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        HeronScheduleRegistry registry = registry(scheduler, new HeronScheduleProperties());

        registry.repeating("production-worker-heartbeat", Duration.ofSeconds(10), () -> { });

        verify(scheduler).scheduleAtFixedRate(any(), eq(10_000L), eq(10_000L), eq(TimeUnit.MILLISECONDS));
        assertTrue(registry.snapshot().isEmpty());
    }

    /** 注册表是 @Component，配置类靠它身上的 @EnableConfigurationProperties 注册，这里验证这条链路成立。 */
    @Test
    @DisplayName("作为组件装配时同时提供 HeronScheduleProperties")
    void componentRegistrationAlsoProvidesPropertiesBean() {
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);

        try (var context = new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            context.registerBean("scheduledExecutorService", ScheduledExecutorService.class, () -> scheduler);
            context.register(HeronScheduleRegistry.class);
            context.refresh();

            HeronScheduleProperties properties = context.getBean(HeronScheduleProperties.class);
            assertTrue(properties.isEnabled());
            assertTrue(properties.getTasks().isEmpty());
        }
    }
}
