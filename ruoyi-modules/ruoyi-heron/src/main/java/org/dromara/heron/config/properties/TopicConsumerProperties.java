package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Locale;
import java.util.Set;

/**
 * Topic 消费者灰度开关。
 *
 * <p>配置前缀与 Topic Engine 对齐：{@code heron.topic.engine}。空 allowlist 表示
 * 即使模式为 TOPIC 也不自动生产，避免只改一个枚举就把全部账号切到新链路。
 */
@Data
@ConfigurationProperties(prefix = "heron.topic.engine")
public class TopicConsumerProperties {

    /** LEGACY / SHADOW / TOPIC；图文和 Vibe 分开切流。 */
    private String articleConsumerMode = "LEGACY";
    private String vibeConsumerMode = "LEGACY";

    private Set<String> articleAccountAllowlist = Set.of();
    private Set<String> vibeAccountAllowlist = Set.of();

    /**
     * SHADOW 专属账号白名单；与 TOPIC allowlist 分开，避免“观察”被误当成“切流”。
     * SHADOW 只并行启动一条 V3 Run 做对照，正式产出仍走 LEGACY。
     */
    private Set<String> articleShadowAccountAllowlist = Set.of();
    private Set<String> vibeShadowAccountAllowlist = Set.of();

    public boolean articleTopicEnabled(String account) {
        return topicEnabled(articleConsumerMode, articleAccountAllowlist, account);
    }

    public boolean vibeTopicEnabled(String account) {
        return topicEnabled(vibeConsumerMode, vibeAccountAllowlist, account);
    }

    public boolean articleShadowEnabled(String account) {
        return shadowEnabled(articleConsumerMode, articleShadowAccountAllowlist, account);
    }

    public boolean vibeShadowEnabled(String account) {
        return shadowEnabled(vibeConsumerMode, vibeShadowAccountAllowlist, account);
    }

    private static boolean shadowEnabled(String mode, Set<String> allowlist, String account) {
        return "SHADOW".equalsIgnoreCase(mode == null ? "" : mode.trim())
            && account != null && !account.isBlank()
            && allowlist != null && allowlist.contains(account.toLowerCase(Locale.ROOT));
    }

    private static boolean topicEnabled(String mode, Set<String> allowlist, String account) {
        return "TOPIC".equalsIgnoreCase(mode == null ? "" : mode.trim())
            && account != null && !account.isBlank()
            && allowlist != null && allowlist.contains(account.toLowerCase(Locale.ROOT));
    }
}
