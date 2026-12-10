package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Crawl4AI Cloud：配了 Key 时可在 Firecrawl 之后按需再试一次取证。
 *
 * <p>密钥只从部署环境注入，不落库、不写日志。
 */
@Data
@ConfigurationProperties(prefix = "heron.crawl4ai")
public class HeronCrawl4aiProperties {

    /** Cloud API Key（环境变量 {@code HERON_CRAWL4AI_API_KEY}）；留空即从不调用。 */
    private String apiKey = "";
}
