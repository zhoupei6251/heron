package org.dromara.heron.app.config;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.config.properties.HeronNewsProperties;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * 开发环境发布出口守卫：dev / local / test profile 默认只允许 sandbox。
 *
 * <p>浏览器自动化出口在 dev 被误点「确认」会直接发到真实平台；这里让启动阶段就失败，
 * 而不是等第一条视频发出去才发现。需要本地联调真实出口时显式加
 * {@code heron.publish.allow-real-in-dev=true}，并自行承担账号风险。
 */
@Slf4j
@Component
public class HeronPublishGuard {

    private static final String SANDBOX = "sandbox";

    private final Environment environment;
    private final HeronNewsProperties news;

    public HeronPublishGuard(Environment environment, HeronNewsProperties news) {
        this.environment = environment;
        this.news = news;
    }

    @PostConstruct
    public void check() {
        if (!environment.acceptsProfiles(Profiles.of("dev", "local", "test"))) {
            return;
        }
        boolean allowReal = environment.getProperty("heron.publish.allow-real-in-dev", Boolean.class, false);
        String adapter = news.getPublishAdapter();
        if (adapter == null || adapter.isBlank() || SANDBOX.equalsIgnoreCase(adapter)) {
            log.info("Heron dev 发布出口=sandbox，不会触达真实平台");
            return;
        }
        if (allowReal) {
            log.warn("Heron dev 发布出口={}，已显式允许真实发布；请确认账号与内容", adapter);
            return;
        }
        throw new IllegalStateException("dev profile 只允许 sandbox 发布出口，当前为 " + adapter
            + "；如确需真实发布，设置 heron.publish.allow-real-in-dev=true");
    }
}
