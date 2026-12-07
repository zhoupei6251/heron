package org.dromara.heron.config.properties;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 生产 Worker 执行器配置绑定契约：默认 PLATFORM / 上限 4；非法线程模式与非法上限在绑定期直接拒绝。
 * 纯 JUnit 5，不起 Spring 上下文、不连库。
 */
@DisplayName("生产 Worker 执行器配置绑定")
class HeronProductionWorkerPropertiesTest {

    @Test
    @DisplayName("默认平台线程模式，在飞任务上限沿用改造前合计 4 条")
    void defaultsToPlatformWithFourPermits() {
        var properties = new HeronProductionWorkerProperties();
        assertEquals(HeronProductionWorkerProperties.ThreadMode.PLATFORM, properties.getThreadMode());
        assertEquals(4, properties.getMaxConcurrentTasks());
    }

    @Test
    @DisplayName("VIRTUAL 取值可绑定，大小写不敏感")
    void bindsVirtualModeCaseInsensitive() {
        var properties = new HeronProductionWorkerProperties();
        properties.setThreadMode("virtual");
        assertEquals(HeronProductionWorkerProperties.ThreadMode.VIRTUAL, properties.getThreadMode());
    }

    @Test
    @DisplayName("未知线程模式启动即报错，不静默降级")
    void rejectsUnknownThreadMode() {
        var properties = new HeronProductionWorkerProperties();
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
            () -> properties.setThreadMode("ASYNC"));
        assertEquals("heron.production.worker.thread-mode 非法取值: ASYNC，允许 PLATFORM/VIRTUAL", e.getMessage());
    }

    @Test
    @DisplayName("空线程模式取值同样拒绝")
    void rejectsBlankThreadMode() {
        var properties = new HeronProductionWorkerProperties();
        assertThrows(IllegalArgumentException.class, () -> properties.setThreadMode("  "));
    }

    @Test
    @DisplayName("并发上限必须 >= 1")
    void rejectsMaxConcurrentTasksBelowOne() {
        var properties = new HeronProductionWorkerProperties();
        assertThrows(IllegalArgumentException.class, () -> properties.setMaxConcurrentTasks(0));
    }
}
