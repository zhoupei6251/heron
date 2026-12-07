package org.dromara.heron.studio.production;

import org.dromara.heron.kernel.schedule.HeronScheduleRegistry;
import org.dromara.heron.kernel.support.ProductionArtifactService;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;

/**
 * 云端孤儿元数据保留 15 天；仍存在的对象必须走带发布保护的版本清理。
 */
@Slf4j
public class ProductionArtifactCleanupRunner {

    private static final int POLL_SECONDS = 3600;
    private static final Duration RETENTION = Duration.ofDays(15);
    private final ProductionArtifactService artifacts;
    private final HeronScheduleRegistry schedule;

    public ProductionArtifactCleanupRunner(ProductionArtifactService artifacts, HeronScheduleRegistry schedule) {
        this.artifacts = artifacts;
        this.schedule = schedule;
    }

    @PostConstruct
    public void start() {
        schedule.fixedDelay("production-artifact-cleanup", Duration.ofSeconds(POLL_SECONDS), this::tick);
        log.info("Heron 云端孤儿元数据 15 天保留清理调度已启用");
    }

    public void tick() {
        try {
            artifacts.cleanupExpiredUploads(RETENTION);
        } catch (RuntimeException e) {
            log.warn("云端产物过期清理调度失败", e);
        }
    }
}
