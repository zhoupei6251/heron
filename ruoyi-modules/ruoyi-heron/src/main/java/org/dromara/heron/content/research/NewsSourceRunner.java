package org.dromara.heron.content.research;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.api.INewsSourceService;
import org.dromara.heron.kernel.schedule.HeronScheduleRegistry;

import java.time.Duration;

/**
 * 到期采集调度。任务体不抛异常（注册表也会兜底），固定延时的 future 不会因此被取消。
 */
@Slf4j
public class NewsSourceRunner {

    private static final int POLL_SECONDS = 30;
    private final INewsSourceService sources;
    private final HeronScheduleRegistry schedule;

    public NewsSourceRunner(INewsSourceService sources, HeronScheduleRegistry schedule) {
        this.sources = sources;
        this.schedule = schedule;
    }

    /** 注册每 30 秒一次的 {@code collectDue} 轮询；单个来源失败已在服务内记入来源行，不会中断调度。 */
    @PostConstruct
    public void start() {
        schedule.fixedDelay("news-source-collect", Duration.ofSeconds(POLL_SECONDS), this::tick);
        log.info("Heron 新闻来源采集调度已启用");
    }

    void tick() {
        try {
            sources.collectDue();
        } catch (RuntimeException e) {
            log.warn("新闻来源采集调度失败", e);
        }
    }
}
