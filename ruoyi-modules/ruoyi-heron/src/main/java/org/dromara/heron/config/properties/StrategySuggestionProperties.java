package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 策略建议(StrategySuggestion)开关。
 *
 * <p>默认关闭：关闭时不生成任何建议；已审批的建议读取不受此开关影响。
 */
@Data
@ConfigurationProperties(prefix = "heron.content.strategy-suggestion")
public class StrategySuggestionProperties {

    /** 建议生成总开关；false 时 {@code propose} 拒绝落库。 */
    private boolean enabled = false;
}
