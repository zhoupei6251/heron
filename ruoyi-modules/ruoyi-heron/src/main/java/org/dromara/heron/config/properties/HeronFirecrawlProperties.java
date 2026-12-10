package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Firecrawl Cloud：只有配了 Key 才会在图文取证需要时按需调用。
 *
 * <p>密钥只从部署环境注入，不落库、不写日志。
 */
@Data
@ConfigurationProperties(prefix = "heron.firecrawl")
public class HeronFirecrawlProperties {

    /** Cloud API Key（环境变量 {@code HERON_FIRECRAWL_API_KEY}）；留空即从不调用 Firecrawl。 */
    private String apiKey = "";
}
