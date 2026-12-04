package org.dromara.heron.studio.production;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.config.properties.HeronVibeProperties;
import org.dromara.heron.distribution.publish.PublishScheduler;
import org.dromara.heron.domain.HeronAutoSlot;
import org.springframework.scheduling.support.CronExpression;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 自动产出与发布调度：配置里有几条 cron 就注册几个槽位，每条触发一次「最多产出/发布一条」。
 *
 * <p>两种发布模式，二选一：
 * <ul>
 *   <li>{@code publish-after-produce=true}：生产槽跑完且本条确实产出后，立即触发一次库存择优发布；
 *       配置里只需要 {@code auto-slots} 一份清单，发布时机跟随产出完成。</li>
 *   <li>{@code publish-after-produce=false}（默认）：{@code publish-slots} 单独配发布时段，
 *       到点从库存择优发一条；生产失败不影响发布，发布也能固定在流量高峰。</li>
 * </ul>
 * 有积压时不会每分钟发一条——每次触发只发一条，量由部署侧显式定，不是调度扫描频率的副作用。
 * 改槽位要改配置并重启，这是刻意的——定时是部署决定，不是运行期状态。
 */
@Slf4j
public class NewsAutoRunner {
    private static final int POLL_SECONDS = 30;

    private final NewsAutoService auto;
    private final HeronVibeProperties vibe;
    private final PublishScheduler publisher;
    private final ScheduledExecutorService scheduler;
    private final Map<String, CronExpression> crons = new LinkedHashMap<>();
    private final Map<String, LocalDateTime> next = new LinkedHashMap<>();
    private final Map<String, CronExpression> publishCrons = new LinkedHashMap<>();
    private final Map<String, LocalDateTime> publishNext = new LinkedHashMap<>();

    public NewsAutoRunner(NewsAutoService auto, HeronVibeProperties vibe, PublishScheduler publisher,
                         ScheduledExecutorService scheduler) {
        this.auto = auto;
        this.vibe = vibe;
        this.publisher = publisher;
        this.scheduler = scheduler;
    }

    @PostConstruct
    public void start() {
        LocalDateTime now = LocalDateTime.now();
        for (String slot : vibe.getAuto().getSlots()) {
            registerSlot(crons, next, slot, now, "自动产出槽位");
        }
        if (vibe.getAuto().isPublishAfterProduce()) {
            if (vibe.getAuto().getPublishSlots() != null && !vibe.getAuto().getPublishSlots().isEmpty()) {
                log.warn("publish-after-produce 已开启，publish-slots 将被忽略");
            }
        } else {
            for (String slot : vibe.getAuto().getPublishSlots()) {
                registerSlot(publishCrons, publishNext, slot, now, "发布槽位");
            }
        }
        if (!crons.isEmpty()) {
            scheduler.scheduleWithFixedDelay(this::tickSlots, POLL_SECONDS, POLL_SECONDS, TimeUnit.SECONDS);
            log.info("Heron 自动产出调度已启用：{} 个槽位（产出后自动发布：{}）",
                crons.size(), vibe.getAuto().isPublishAfterProduce() ? "是" : "否");
        }
        if (!publishCrons.isEmpty()) {
            scheduler.scheduleWithFixedDelay(this::tickPublishSlots, POLL_SECONDS, POLL_SECONDS, TimeUnit.SECONDS);
            log.info("Heron 发布调度已启用：{} 个时段（每日最多发布 {} 条）", publishCrons.size(), publishCrons.size());
        }
    }

    private void registerSlot(Map<String, CronExpression> target, Map<String, LocalDateTime> targetNext,
                              String slot, LocalDateTime now, String what) {
        try {
            CronExpression expression = CronExpression.parse(slot);
            LocalDateTime due = expression.next(now);
            if (due == null) {
                log.warn("{}没有下次执行时间，已跳过: {}", what, slot);
                return;
            }
            target.put(slot, expression);
            targetNext.put(slot, due);
        } catch (RuntimeException e) {
            log.warn("{} cron 无效，已跳过: {}", what, slot);
        }
    }

    private void tickSlots() {
        LocalDateTime now = LocalDateTime.now();
        for (Map.Entry<String, CronExpression> entry : crons.entrySet()) {
            LocalDateTime due = next.get(entry.getKey());
            if (due == null || now.isBefore(due)) {
                continue;
            }
            boolean alreadyProduced = wasProduced(entry.getKey());
            try {
                auto.tick(entry.getKey());
            } catch (RuntimeException e) {
                // 槽位体自己会把失败写进槽位表；这里只兜住调度线程不被取消
                log.warn("自动产出槽位执行异常: {}", entry.getKey(), e);
            }
            // 只发「本次刚产出的」：跳过、失败或重复触发都不顺手发库存里的旧片
            if (vibe.getAuto().isPublishAfterProduce() && !alreadyProduced && produced(entry.getKey())) {
                try {
                    publisher.publishBest();
                } catch (RuntimeException e) {
                    log.warn("产出后自动发布异常 slot={}", entry.getKey(), e);
                }
            }
            // 用产出结束后的当前时间算下一次：渲染耗时跨过下一个槽位时，
            // 不能拿触发时刻的旧 now 反复补跑同一个已过去的槽位
            LocalDateTime after = entry.getValue().next(LocalDateTime.now());
            if (after != null) {
                next.put(entry.getKey(), after);
            }
        }
        try {
            int retried = auto.retryFailedSlots();
            // 补跑也可能产出：产出了就同样给一次发布机会，否则失败槽位补出来的片子要等到明天
            if (retried > 0 && vibe.getAuto().isPublishAfterProduce()) {
                try {
                    publisher.publishBest();
                } catch (RuntimeException e) {
                    log.warn("补跑产出后自动发布异常", e);
                }
            }
        } catch (RuntimeException e) {
            log.warn("失败槽位补跑扫描异常", e);
        }
    }

    /** 本次触发前该槽位是否已经产过；读不到按「没产过」处理，库存预占会兜住重复发布。 */
    private boolean wasProduced(String slotTime) {
        return vibe.getAuto().isPublishAfterProduce() && produced(slotTime);
    }

    private boolean produced(String slotTime) {
        try {
            HeronAutoSlot slot = auto.slot(slotTime);
            return slot != null && "produced".equals(slot.getStatus());
        } catch (RuntimeException e) {
            // 调度线程不能因为一次状态读取失败被取消
            log.warn("读取槽位状态失败 slot={}: {}", slotTime, e.getMessage());
            return false;
        }
    }

    /** 发布时段：到点只发一条（择优），间隔期间库里再多的积压也不发。 */
    private void tickPublishSlots() {
        LocalDateTime now = LocalDateTime.now();
        for (Map.Entry<String, CronExpression> entry : publishCrons.entrySet()) {
            LocalDateTime due = publishNext.get(entry.getKey());
            if (due == null || now.isBefore(due)) {
                continue;
            }
            try {
                // 自动发布只走库存择优：旧 confirmPending 旁路已停；
                // 即使产出后立即触发，也要先过 Curator 评分，不会直发未评分的成片。
                publisher.publishBest();
            } catch (RuntimeException e) {
                log.warn("库存择优发布异常", e);
            }
            LocalDateTime after = entry.getValue().next(now);
            if (after != null) {
                publishNext.put(entry.getKey(), after);
            }
        }
    }
}
