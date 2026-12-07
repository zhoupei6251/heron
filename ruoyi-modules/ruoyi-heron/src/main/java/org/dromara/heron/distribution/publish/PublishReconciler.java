package org.dromara.heron.distribution.publish;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronNewsPublishAttempt;
import org.dromara.heron.kernel.schedule.HeronScheduleRegistry;
import org.dromara.heron.persistence.mapper.HeronNewsPublishAttemptMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 发布回执对账：扫描长时间停在 {@code submitted}/{@code unknown} 的尝试并告警。
 *
 * <p>平台没有可用的回执查询接口时，这里只能做到「发现并告警」，不能把未知写成已发布：
 * 写错一次就会让库存、发布锁和单位经济全部建立在假事实上。因此本类不修改尝试状态，
 * 也不触发重发；拿到平台明确回执后，再由人工或后续适配器走 {@link NewsPublishAttempts#resolve}。
 *
 * <p>扫描间隔与超时都走配置；默认每小时一次、24 小时未回执告警。
 */
@Slf4j
@Component
public class PublishReconciler {

    private final HeronNewsPublishAttemptMapper attempts;
    private final HeronScheduleRegistry schedule;
    private final int staleHours;

    /** 扫描间隔（毫秒）；字段默认值让单测直接 new 出来也能注册。 */
    @Value("${heron.publish.reconcile-interval-ms:3600000}")
    private long intervalMs = 3_600_000L;

    /** 首次扫描前的等待（毫秒），避免启动瞬间和别的初始化抢 DB。 */
    @Value("${heron.publish.reconcile-initial-delay-ms:60000}")
    private long initialDelayMs = 60_000L;

    public PublishReconciler(HeronNewsPublishAttemptMapper attempts,
                             HeronScheduleRegistry schedule,
                             @Value("${heron.publish.reconcile-stale-hours:24}") int staleHours) {
        this.attempts = attempts;
        this.schedule = schedule;
        this.staleHours = Math.max(1, staleHours);
    }

    @PostConstruct
    public void start() {
        schedule.fixedDelay("publish-reconcile",
            Duration.ofMillis(Math.max(0L, initialDelayMs)),
            Duration.ofMillis(Math.max(1L, intervalMs)),
            this::scan);
    }

    /**
     * 定时扫描；返回本次发现的超时尝试数，便于测试与手工触发。
     *
     * <p>只读：查到后逐条 WARN，带 attemptId、candidateId、versionId 与停留时长，
     * 运维据此去平台后台核对，而不是让系统猜。
     */
    public int scan() {
        LocalDateTime before = LocalDateTime.now().minusHours(staleHours);
        List<HeronNewsPublishAttempt> stale = attempts.staleActive(before);
        if (stale == null || stale.isEmpty()) {
            return 0;
        }
        for (HeronNewsPublishAttempt attempt : stale) {
            log.warn("发布回执超时未确认 attemptId={} candidateId={} versionId={} status={} updatedAt={}",
                attempt.getId(), attempt.getCandidateId(), attempt.getVersionId(), attempt.getStatus(),
                attempt.getUpdatedAt());
        }
        log.warn("发布回执对账：{} 条超过 {} 小时未确认，保持原状态，不自动重发", stale.size(), staleHours);
        return stale.size();
    }
}
