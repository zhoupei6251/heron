package org.dromara.heron.kernel.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * Heron 运行指标的唯一出口。
 *
 * <p>只依赖 Micrometer 门面，不把 actuator 带进业务模块；registry 由宿主应用提供，
 * 没有 registry 时退化为进程内 SimpleMeterRegistry，单测和 CLI 运行不需要为了指标启动 Spring。
 *
 * <p>指标名保持稳定，Grafana 面板和告警直接按名字取：
 * {@code heron.run.completed}、{@code heron.recovery.ticks}、{@code heron.stage.duration}、
 * {@code heron.publish.outcome}、{@code heron.run.cost.yuan}。
 */
@Component
public class RunMetrics {

    private static final RunMetrics NOOP = new RunMetrics(new SimpleMeterRegistry());

    private final MeterRegistry registry;

    @Autowired
    public RunMetrics(ObjectProvider<MeterRegistry> registryProvider) {
        this(registryProvider.getIfAvailable(SimpleMeterRegistry::new));
    }

    private RunMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    /** 只记录、不导出的实例，供单测或非 Spring 调用点使用。 */
    public static RunMetrics noop() {
        return NOOP;
    }

    static RunMetrics forRegistry(MeterRegistry registry) {
        return new RunMetrics(registry);
    }

    public void runCompleted(boolean success, String errorCode) {
        counter("heron.run.completed", "outcome", success ? "succeeded" : "failed",
            "errorCode", tag(errorCode)).increment();
    }

    public void recoveryTick(String outcome) {
        counter("heron.recovery.ticks", "outcome", tag(outcome)).increment();
    }

    public void stageCompleted(String stage, long elapsedMs) {
        Timer.builder("heron.stage.duration")
            .tag("stage", tag(stage))
            .publishPercentiles(0.5, 0.95)
            .register(registry)
            .record(Math.max(0, elapsedMs), TimeUnit.MILLISECONDS);
    }

    public void publishOutcome(String platform, String outcome) {
        counter("heron.publish.outcome", "platform", tag(platform), "outcome", tag(outcome)).increment();
    }

    public void runCost(String lane, double yuan) {
        DistributionSummary.builder("heron.run.cost.yuan")
            .tag("lane", tag(lane))
            .register(registry)
            .record(Math.max(0, yuan));
    }

    /** Topic 选择结果：line + decision，用于观察影子与真实切流差异。 */
    public void topicSelected(String line, String decision) {
        counter("heron.topic.selected", "line", tag(line), "decision", tag(decision)).increment();
    }

    /** 子任务 CAS 冲突：两个 Worker 同时领取同一节点。 */
    public void taskLeaseConflict(String nodeKey) {
        counter("heron.run.task.cas_conflict", "node", tag(nodeKey)).increment();
    }

    /** 认领并发/过期/跨项目冲突。 */
    public void reservationConflict(String reason) {
        counter("heron.topic.reservation.conflict", "reason", tag(reason)).increment();
    }

    /** 视觉换图或规划因权利证据失败。 */
    public void visualRightsFailure(String reason) {
        counter("heron.article.visual.rights_failure", "reason", tag(reason)).increment();
    }

    /** ENFORCE 下缺少独立审稿结论。 */
    public void independentReviewMissing(String reviewType) {
        counter("heron.article.review.independent_missing", "type", tag(reviewType)).increment();
    }

    private Counter counter(String name, String... tags) {
        return Counter.builder(name).tags(tags).register(registry);
    }

    private static String tag(String value) {
        return value == null || value.isBlank() ? "unknown" : value;
    }
}
