package org.dromara.heron.app.config;

import org.dromara.heron.config.properties.HeronPublishProperties;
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
        HeronPublishProperties publish = new HeronPublishProperties();
        publish.setAdapter("douyin-cli");

        assertThrows(IllegalStateException.class, () -> new HeronPublishGuard(environment, publish).check());
    }

    @Test
    @DisplayName("dev + sandbox 放行")
    void allowsSandboxInDev() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("dev");
        HeronPublishProperties publish = new HeronPublishProperties();
        publish.setAdapter("sandbox");

        assertDoesNotThrow(() -> new HeronPublishGuard(environment, publish).check());
    }

    @Test
    @DisplayName("显式 allow-real-in-dev 后才放行真实出口")
    void allowsRealAdapterWithExplicitOptIn() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("dev");
        HeronPublishProperties publish = new HeronPublishProperties();
        publish.setAdapter("douyin-cli");
        publish.setAllowRealInDev(true);

        assertDoesNotThrow(() -> new HeronPublishGuard(environment, publish).check());
    }

    @Test
    @DisplayName("prod 不受 dev 守卫限制")
    void ignoresProdProfile() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("prod");
        HeronPublishProperties publish = new HeronPublishProperties();
        publish.setAdapter("douyin-cli");

        assertDoesNotThrow(() -> new HeronPublishGuard(environment, publish).check());
    }
}
