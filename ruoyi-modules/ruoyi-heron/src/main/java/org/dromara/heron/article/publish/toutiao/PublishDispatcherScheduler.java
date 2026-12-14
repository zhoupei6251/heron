package org.dromara.heron.article.publish.toutiao;

import lombok.RequiredArgsConstructor;
import org.dromara.heron.config.properties.ArticlePublishProperties;
import org.dromara.heron.kernel.schedule.HeronScheduleRegistry;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.time.ZoneId;

/**
 * 发布 outbox 调度：每 5 分钟最多处理一条。
 *
 * <p>不在每个自动槽位 tick 里直接发；这样账号忙、配额、最小间隔都会自然推迟，
 * 不会因为槽位集中在整点而连续打开浏览器。
 */
@Component
@RequiredArgsConstructor
public class PublishDispatcherScheduler {

    private final PublishDispatcher dispatcher;
    private final ArticlePublishProperties policy;
    private final HeronScheduleRegistry schedule;

    @PostConstruct
    public void start() {
        if (!policy.isEnabled()) return;
        schedule.cron("article-publish-dispatch", policy.getDispatchCron(), ZoneId.of("Asia/Shanghai"),
            dispatcher::dispatchPending);
    }
}
