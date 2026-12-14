package org.dromara.heron.video.auto;

import org.dromara.heron.video.workbench.VideoWorkServiceImpl;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.kernel.schedule.HeronScheduleRegistry;

import java.time.Duration;

/**
 * 过期成片定时清理：本地副本保留 15 天，到期由 {@code cleanupExpired} 按版本删除。
 * 发布保护、活动任务与 .keep 都在清理内部判定；任务体不抛异常（注册表也会兜底），
 * 固定延时的 future 不会因此被取消。
 */
@Slf4j
public class VideoCleanupRunner {

    private static final int POLL_SECONDS = 3600;
    private final VideoWorkServiceImpl maintenance;
    private final HeronScheduleRegistry schedule;

    public VideoCleanupRunner(VideoWorkServiceImpl maintenance, HeronScheduleRegistry schedule) {
        this.maintenance = maintenance;
        this.schedule = schedule;
    }

    @PostConstruct
    public void start() {
        schedule.fixedDelay("news-work-cleanup", Duration.ofSeconds(POLL_SECONDS), this::tick);
        log.info("Heron 成片 15 天保留清理调度已启用");
    }

    public void tick() {
        try {
            maintenance.cleanupExpired(false);
        } catch (RuntimeException e) {
            log.warn("成片过期清理调度失败", e);
        }
    }
}
