package org.dromara.heron.kernel.schedule;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Heron 部署级定时任务的唯一注册入口。
 *
 * <p>任务体仍然留在各自的业务包里（谁的业务谁实现），这里只收口「注册到线程池」这一层。
 * 之前每个类自己写三行 {@code scheduler.scheduleWithFixedDelay(...)}，结果是间隔散成十几个常量、
 * 关停各写各的、启动后没有任何一张能看全的清单。本类负责三件事：
 *
 * <ol>
 *   <li><b>注册</b>：所有部署级任务都从这里进 {@code scheduledExecutorService}，名字、节奏、开关在一处留痕；</li>
 *   <li><b>兜底</b>：任务体抛出任何 {@link Throwable} 只记日志，不让固定延时的 future 被取消
 *       （以前每个类都要自己 try/catch，漏一个就静默停摆）；</li>
 *   <li><b>可观测</b>：启动完成后打一张任务清单，关停时统一 cancel。</li>
 * </ol>
 *
 * <p>边界说明：Run 心跳、研究租约这类跟着单个运行实例生灭的临时 future 走 {@link #repeating}，
 * 生命周期归调用方，不进启动清单；{@code ResearchLeaseKeeper} 为每条研究任务单独开线程，
 * 是有意的隔离，仍在原地不动。
 *
 * <p>cron 任务按 {@value #CRON_PUMP_SECONDS} 秒的泵检查是否到点，精度即泵间隔；
 * 同一任务上一拍没结束则跳过本槽并告警，不做补跑——避免长任务把槽位越堆越多。
 * 这是与 {@code @Scheduled(cron = ...)} 唯一的行为差异，任务本身按分钟槽位取时间，不受影响。
 */
@Slf4j
@Component
@EnableConfigurationProperties(HeronScheduleProperties.class)
public class HeronScheduleRegistry {

    /** cron 泵的检查间隔（秒）。 */
    static final int CRON_PUMP_SECONDS = 10;

    /** 注册到线程池的任务类型。 */
    public enum Mode {
        /** 固定延时：上一拍结束后再等一个间隔，天然不会自我叠加。 */
        FIXED_DELAY,
        /** cron 表达式：由泵按到点触发，一个槽位只触发一次。 */
        CRON
    }

    /**
     * 启动清单里的一行。
     *
     * @param name     任务名，与配置 {@code heron.schedule.tasks.<name>} 一致
     * @param mode     调度方式
     * @param schedule 间隔或 cron 表达式，用于人工核对
     * @param active   是否真的注册进了线程池
     * @param note     未注册的原因；已注册为空串
     */
    public record TaskInfo(String name, Mode mode, String schedule, boolean active, String note) {
    }

    private final ScheduledExecutorService scheduler;
    private final HeronScheduleProperties properties;
    private final Map<String, TaskInfo> catalog = new ConcurrentHashMap<>();
    private final List<ScheduledFuture<?>> futures = new CopyOnWriteArrayList<>();

    public HeronScheduleRegistry(@Qualifier("scheduledExecutorService") ScheduledExecutorService scheduler,
                                 HeronScheduleProperties properties) {
        this.scheduler = scheduler;
        this.properties = properties;
    }

    /**
     * 注册固定延时任务：首次等待一个间隔后开始，之后每拍结束再等一个间隔。
     *
     * @param name     任务名，同时是配置覆盖的 key
     * @param interval 默认间隔；配置里有覆盖时以配置为准
     * @param body     任务体，允许抛异常，由注册表兜住
     */
    public void fixedDelay(String name, Duration interval, Runnable body) {
        // 首次等待跟随最终生效的间隔：配置把间隔改大时，不该还按旧间隔先跑一拍
        HeronScheduleProperties.Task override = properties.task(name);
        Duration effective = resolve(override == null ? null : override.getInterval(), interval);
        fixedDelay(name, effective, effective, body);
    }

    /**
     * 注册固定延时任务，显式指定首次等待。
     *
     * @param name         任务名
     * @param initialDelay 默认首次等待；配置里有覆盖时以配置为准
     * @param interval     默认间隔；配置里有覆盖时以配置为准
     * @param body         任务体
     */
    public void fixedDelay(String name, Duration initialDelay, Duration interval, Runnable body) {
        HeronScheduleProperties.Task override = properties.task(name);
        Duration effectiveInterval = resolve(override == null ? null : override.getInterval(), interval);
        Duration effectiveInitial = resolve(override == null ? null : override.getInitialDelay(), initialDelay);
        String blocked = blockedReason(name);
        if (blocked != null) {
            catalog.put(name, new TaskInfo(name, Mode.FIXED_DELAY, describe(effectiveInterval), false, blocked));
            log.info("定时任务 {} 未注册：{}", name, blocked);
            return;
        }
        long intervalMs = Math.max(1L, effectiveInterval.toMillis());
        long initialMs = Math.max(0L, effectiveInitial.toMillis());
        ScheduledFuture<?> future = scheduler.scheduleWithFixedDelay(
            guard(name, body), initialMs, intervalMs, TimeUnit.MILLISECONDS);
        futures.add(future);
        catalog.put(name, new TaskInfo(name, Mode.FIXED_DELAY, describe(effectiveInterval), true, ""));
    }

    /**
     * 注册 cron 任务；表达式为空或 {@code "-"} 视为未启用，只记清单不注册。
     *
     * @param name       任务名
     * @param expression 默认 cron 表达式；配置 {@code tasks.<name>.cron} 可覆盖
     * @param zone       时区，为空取系统默认
     * @param body       任务体
     */
    public void cron(String name, String expression, ZoneId zone, Runnable body) {
        HeronScheduleProperties.Task override = properties.task(name);
        String effective = override != null && override.getCron() != null ? override.getCron() : expression;
        String blocked = blockedReason(name);
        if (blocked != null) {
            catalog.put(name, new TaskInfo(name, Mode.CRON, String.valueOf(effective), false, blocked));
            log.info("定时任务 {} 未注册：{}", name, blocked);
            return;
        }
        if (effective == null || effective.isBlank() || "-".equals(effective.trim())) {
            catalog.put(name, new TaskInfo(name, Mode.CRON, "-", false, "cron 为空或 \"-\""));
            log.info("定时任务 {} 未注册：cron 为空或 \"-\"", name);
            return;
        }
        CronExpression parsed;
        try {
            parsed = CronExpression.parse(effective.trim());
        } catch (RuntimeException e) {
            catalog.put(name, new TaskInfo(name, Mode.CRON, effective, false, "cron 无效"));
            log.warn("定时任务 {} 未注册：cron 无效 {}", name, effective);
            return;
        }
        ZoneId effectiveZone = zone == null ? ZoneId.systemDefault() : zone;
        AtomicReference<LocalDateTime> next = new AtomicReference<>(parsed.next(LocalDateTime.now(effectiveZone)));
        if (next.get() == null) {
            catalog.put(name, new TaskInfo(name, Mode.CRON, effective, false, "cron 没有下次执行时间"));
            log.warn("定时任务 {} 未注册：cron 没有下次执行时间 {}", name, effective);
            return;
        }
        AtomicBoolean running = new AtomicBoolean();
        Runnable trigger = () -> {
            LocalDateTime now = LocalDateTime.now(effectiveZone);
            LocalDateTime due = next.get();
            if (due == null || now.isBefore(due)) {
                return;
            }
            // 先推进下次时间再执行：任务跑得再久也不会在同一槽位反复触发
            next.set(parsed.next(now));
            if (!running.compareAndSet(false, true)) {
                log.warn("定时任务 {} 上一拍尚未结束，跳过槽位 {}", name, due);
                return;
            }
            try {
                body.run();
            } finally {
                running.set(false);
            }
        };
        ScheduledFuture<?> future = scheduler.scheduleWithFixedDelay(
            guard(name, trigger), CRON_PUMP_SECONDS, CRON_PUMP_SECONDS, TimeUnit.SECONDS);
        futures.add(future);
        catalog.put(name, new TaskInfo(name, Mode.CRON, effective + " @" + effectiveZone.getId(), true, ""));
    }

    /**
     * 运行期临时周期任务（Run 心跳等）：不进启动清单，取消由调用方负责。
     *
     * @param name     任务名，只用于异常日志
     * @param interval 周期
     * @param body     任务体
     * @return 可取消的句柄
     */
    public ScheduledFuture<?> repeating(String name, Duration interval, Runnable body) {
        long intervalMs = Math.max(1L, interval.toMillis());
        return scheduler.scheduleAtFixedRate(guard(name, body), intervalMs, intervalMs, TimeUnit.MILLISECONDS);
    }

    /** 当前清单快照，按任务名排序，供启动日志与健康检查使用。 */
    public List<TaskInfo> snapshot() {
        return catalog.values().stream()
            .sorted(Comparator.comparing(TaskInfo::name))
            .toList();
    }

    /** 启动完成后统一打一张表：哪些在跑、跑多快、哪些没开以及为什么。 */
    @EventListener(ApplicationReadyEvent.class)
    public void logStartupCatalog() {
        List<TaskInfo> tasks = snapshot();
        if (tasks.isEmpty()) {
            log.info("Heron 定时任务清单为空：没有任何任务注册");
            return;
        }
        StringBuilder table = new StringBuilder();
        for (TaskInfo task : tasks) {
            table.append(System.lineSeparator())
                .append("  ").append(task.active() ? "[on ] " : "[off] ")
                .append(String.format("%-32s", task.name()))
                .append(String.format("%-36s", task.schedule()))
                .append(task.mode())
                .append(task.note().isEmpty() ? "" : "  <- " + task.note());
        }
        log.info("Heron 定时任务清单：{} 项，已注册 {} 项{}",
            tasks.size(), tasks.stream().filter(TaskInfo::active).count(), table);
    }

    /** 应用关停时统一取消，避免线程池收尾阶段还有任务往里提交。 */
    @PreDestroy
    public void shutdown() {
        int cancelled = 0;
        for (ScheduledFuture<?> future : futures) {
            if (future.cancel(false)) {
                cancelled++;
            }
        }
        futures.clear();
        log.info("Heron 定时任务已取消 {} 项", cancelled);
    }

    /** 任务体兜底：抛出任何异常都只记日志，固定延时的 future 不会因此被取消。 */
    private Runnable guard(String name, Runnable body) {
        return () -> {
            try {
                body.run();
            } catch (Throwable t) {
                log.error("定时任务 {} 执行失败，本拍跳过，下一拍照常", name, t);
            }
        };
    }

    private String blockedReason(String name) {
        if (!properties.isEnabled()) {
            return "heron.schedule.enabled=false";
        }
        HeronScheduleProperties.Task override = properties.task(name);
        if (override != null && Boolean.FALSE.equals(override.getEnabled())) {
            return "heron.schedule.tasks." + name + ".enabled=false";
        }
        return null;
    }

    private static Duration resolve(Duration configured, Duration fallback) {
        return configured != null ? configured : fallback;
    }

    private static String describe(Duration duration) {
        long seconds = duration.toSeconds();
        if (seconds >= 3600 && seconds % 3600 == 0) {
            return "每 " + (seconds / 3600) + " 小时";
        }
        if (seconds >= 60 && seconds % 60 == 0) {
            return "每 " + (seconds / 60) + " 分钟";
        }
        if (seconds >= 1) {
            return "每 " + seconds + " 秒";
        }
        return "每 " + duration.toMillis() + " 毫秒";
    }
}
