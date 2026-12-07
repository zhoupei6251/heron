package org.dromara.heron.kernel.observability;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@DisplayName("运行指标：稳定指标名与标签")
class RunMetricsTest {

    @Test
    @DisplayName("Run 完成、恢复、阶段、发布、成本都落到约定指标")
    void recordsStableMeters() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        RunMetrics metrics = RunMetrics.forRegistry(registry);

        metrics.runCompleted(true, null);
        metrics.runCompleted(false, "run_cost_limit");
        metrics.recoveryTick("ok");
        metrics.stageCompleted("director", 1234);
        metrics.publishOutcome("douyin", "succeeded");
        metrics.runCost("vibe_video", 0.42);

        assertEquals(1.0, registry.get("heron.run.completed")
            .tag("outcome", "succeeded").tag("errorCode", "unknown").counter().count());
        assertEquals(1.0, registry.get("heron.run.completed")
            .tag("outcome", "failed").tag("errorCode", "run_cost_limit").counter().count());
        assertEquals(1.0, registry.get("heron.recovery.ticks").tag("outcome", "ok").counter().count());
        assertNotNull(registry.get("heron.stage.duration").tag("stage", "director").timer());
        assertEquals(1.0, registry.get("heron.publish.outcome")
            .tag("platform", "douyin").tag("outcome", "succeeded").counter().count());
        assertEquals(0.42, registry.get("heron.run.cost.yuan").tag("lane", "vibe_video").summary().totalAmount(), 0.001);
    }

    @Test
    @DisplayName("Vibe 契约拒绝、镜头修复类别与出片结果口径落指标")
    void recordsVibeAttentionAndOutcomeMeters() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        RunMetrics metrics = RunMetrics.forRegistry(registry);

        metrics.attentionContractRejected("attention_promise_unfulfilled", "VISUAL");
        metrics.shotRepairCategory("NARRATIVE");
        metrics.vibeRunOutcome("vibe_video", "started");
        metrics.vibeRunOutcome("vibe_video", "effective");

        assertEquals(1.0, registry.get("heron.vibe.attention_contract.rejected")
            .tag("code", "attention_promise_unfulfilled").tag("category", "VISUAL").counter().count());
        assertEquals(1.0, registry.get("heron.vibe.shot.repair").tag("category", "NARRATIVE").counter().count());
        assertEquals(1.0, registry.get("heron.vibe.run.outcome")
            .tag("lane", "vibe_video").tag("outcome", "started").counter().count());
        assertEquals(1.0, registry.get("heron.vibe.run.outcome")
            .tag("lane", "vibe_video").tag("outcome", "effective").counter().count());
    }
}
