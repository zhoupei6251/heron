package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 指标归因的最小样本与窗口口径。 */
@Data
@ConfigurationProperties(prefix = "heron.article.metric")
public class ArticleMetricProperties {
    private int minSampleSize = 20;
    private String defaultWindow = "24h";
}
