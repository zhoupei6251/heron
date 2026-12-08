package org.dromara.heron.config.properties;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Topic 消费者必须同时满足 TOPIC 模式和账号 allowlist，不能只靠枚举切流。 */
class TopicConsumerPropertiesTest {

    @Test
    void topicModeNeedsAllowlistHit() {
        var properties = new TopicConsumerProperties();
        properties.setArticleConsumerMode("TOPIC");
        properties.setArticleAccountAllowlist(Set.of("demo-account"));

        assertThat(properties.articleTopicEnabled("demo-account")).isTrue();
        assertThat(properties.articleTopicEnabled("other-account")).isFalse();
        assertThat(properties.vibeTopicEnabled("demo-account")).isFalse();
    }

    @Test
    void shadowModeUsesItsOwnAllowlistAndNeverCountsAsTopic() {
        var properties = new TopicConsumerProperties();
        properties.setArticleConsumerMode("SHADOW");
        properties.setArticleAccountAllowlist(Set.of("demo-account"));
        properties.setArticleShadowAccountAllowlist(Set.of("demo-account"));

        assertThat(properties.articleShadowEnabled("demo-account")).isTrue();
        assertThat(properties.articleShadowEnabled("other-account")).isFalse();
        assertThat(properties.articleTopicEnabled("demo-account")).isFalse();
    }

    @Test
    void shadowAllowlistDoesNotLeakIntoVibe() {
        var properties = new TopicConsumerProperties();
        properties.setVibeConsumerMode("SHADOW");
        properties.setVibeShadowAccountAllowlist(Set.of("demo-account"));

        assertThat(properties.vibeShadowEnabled("demo-account")).isTrue();
        assertThat(properties.articleShadowEnabled("demo-account")).isFalse();
    }
}
