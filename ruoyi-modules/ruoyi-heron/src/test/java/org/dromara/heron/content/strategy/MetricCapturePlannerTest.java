package org.dromara.heron.content.strategy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 采集计划：24h/72h/7d 时点计算、边界与幂等键口径。 */
@DisplayName("采集计划与时点桶")
class MetricCapturePlannerTest {

    private static final LocalDateTime PUBLISHED = LocalDateTime.of(2026, 12, 7, 10, 0, 0);

    @Test
    @DisplayName("三个窗口按固定偏移算出采集时点")
    void plansThreeWindows() {
        List<MetricCapturePlanner.CaptureWindow> plan = MetricCapturePlanner.plan(PUBLISHED);

        assertEquals(3, plan.size());
        assertEquals(MetricCapturePlanner.WINDOW_24H, plan.get(0).windowKey());
        assertEquals(LocalDateTime.of(2026, 12, 8, 10, 0, 0), plan.get(0).scheduledAt());
        assertEquals(MetricCapturePlanner.WINDOW_72H, plan.get(1).windowKey());
        assertEquals(LocalDateTime.of(2026, 12, 10, 10, 0, 0), plan.get(1).scheduledAt());
        assertEquals(MetricCapturePlanner.WINDOW_7D, plan.get(2).windowKey());
        assertEquals(LocalDateTime.of(2026, 12, 14, 10, 0, 0), plan.get(2).scheduledAt());
    }

    @Test
    @DisplayName("边界：发布后恰好 24h，时点落在次日同一时刻")
    void exactlyTwentyFourHoursBoundary() {
        List<MetricCapturePlanner.CaptureWindow> plan = MetricCapturePlanner.plan(PUBLISHED);
        MetricCapturePlanner.CaptureWindow day = plan.get(0);
        assertEquals(24, day.offset().toHours());
        assertEquals(PUBLISHED.plusHours(24), day.scheduledAt());
    }

    @Test
    @DisplayName("跨天与跨月：晚间发布 +72h 落到三天后同一时刻")
    void crossesDayAndMonth() {
        LocalDateTime late = LocalDateTime.of(2026, 12, 31, 23, 30, 15);
        List<MetricCapturePlanner.CaptureWindow> plan = MetricCapturePlanner.plan(late);
        assertEquals(LocalDateTime.of(2027, 1, 3, 23, 30, 15), plan.get(1).scheduledAt());
        assertEquals(LocalDateTime.of(2027, 1, 7, 23, 30, 15), plan.get(2).scheduledAt());
    }

    @Test
    @DisplayName("发布时间为空时拒绝生成计划")
    void nullPublishedAtRejected() {
        assertThrows(IllegalArgumentException.class, () -> MetricCapturePlanner.plan(null));
    }

    @Test
    @DisplayName("幂等键：同窗口同来源同时桶稳定；窗口/来源不同则键不同")
    void idempotencyKeyIsStableAndDistinct() {
        String first = MetricCapturePlanner.idempotencyKey("article", 1001L, "24h", PUBLISHED, PUBLISHED, "API");
        String again = MetricCapturePlanner.idempotencyKey("article", 1001L, "24h", PUBLISHED, PUBLISHED, "API");
        assertEquals(first, again);
        assertTrue(first.startsWith("article:1001:24h:"));

        String otherWindow = MetricCapturePlanner.idempotencyKey("article", 1001L, "72h", PUBLISHED, PUBLISHED, "API");
        String otherSource = MetricCapturePlanner.idempotencyKey("article", 1001L, "24h", PUBLISHED, PUBLISHED, "MANUAL");
        String otherObject = MetricCapturePlanner.idempotencyKey("news", 1001L, "24h", PUBLISHED, PUBLISHED, "API");
        org.junit.jupiter.api.Assertions.assertNotEquals(first, otherWindow);
        org.junit.jupiter.api.Assertions.assertNotEquals(first, otherSource);
        org.junit.jupiter.api.Assertions.assertNotEquals(first, otherObject);
    }

    @Test
    @DisplayName("来源缺省归一为 MANUAL 并转大写")
    void sourceDefaultedToManual() {
        String key = MetricCapturePlanner.idempotencyKey("news", 2002L, "24h", null, PUBLISHED, "manual");
        assertTrue(key.endsWith(":MANUAL"));
    }

    @Test
    @DisplayName("窗口白名单判定")
    void windowWhitelist() {
        assertTrue(MetricCapturePlanner.isValidWindow("24h"));
        assertTrue(MetricCapturePlanner.isValidWindow("72h"));
        assertTrue(MetricCapturePlanner.isValidWindow("7d"));
        assertTrue(!MetricCapturePlanner.isValidWindow("1h"));
        assertTrue(!MetricCapturePlanner.isValidWindow(null));
    }
}
