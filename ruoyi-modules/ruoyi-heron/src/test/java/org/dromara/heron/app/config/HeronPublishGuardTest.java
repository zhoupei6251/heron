package org.dromara.heron.app.config;

import org.dromara.heron.config.properties.HeronNewsProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DisplayName("dev 发布出口守卫")
class HeronPublishGuardTest {

    @Test
    @DisplayName("dev + douyin-cli 启动即拒绝")
    void rejectsRealAdapterInDev() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("dev");
        HeronNewsProperties news = new HeronNewsProperties();
        news.setPublishAdapter("douyin-cli");

        assertThrows(IllegalStateException.class, () -> new HeronPublishGuard(environment, news).check());
    }

    @Test
    @DisplayName("dev + sandbox 放行")
    void allowsSandboxInDev() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("dev");
        HeronNewsProperties news = new HeronNewsProperties();
        news.setPublishAdapter("sandbox");

        assertDoesNotThrow(() -> new HeronPublishGuard(environment, news).check());
    }

    @Test
    @DisplayName("显式 allow-real-in-dev 后才放行真实出口")
    void allowsRealAdapterWithExplicitOptIn() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("dev");
        environment.setProperty("heron.publish.allow-real-in-dev", "true");
        HeronNewsProperties news = new HeronNewsProperties();
        news.setPublishAdapter("douyin-cli");

        assertDoesNotThrow(() -> new HeronPublishGuard(environment, news).check());
    }

    @Test
    @DisplayName("prod 不受 dev 守卫限制")
    void ignoresProdProfile() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        HeronNewsProperties news = new HeronNewsProperties();
        news.setPublishAdapter("douyin-cli");

        assertDoesNotThrow(() -> new HeronPublishGuard(environment, news).check());
    }
}
