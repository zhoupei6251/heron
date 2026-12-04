package org.dromara.heron.app.config;

import org.dromara.heron.config.properties.ArticleMetricProperties;
import org.dromara.heron.config.properties.ArticlePublishProperties;
import org.dromara.heron.config.properties.ArticleRunProperties;
import org.dromara.heron.config.properties.ArticleV2Properties;
import org.dromara.heron.config.properties.ArticleVisualProperties;
import org.dromara.heron.config.properties.TopicEngineProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 图文 V2 配置入口；每个前缀对应明确业务线。 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({
    TopicEngineProperties.class,
    ArticleV2Properties.class,
    ArticleRunProperties.class,
    ArticleVisualProperties.class,
    ArticlePublishProperties.class,
    ArticleMetricProperties.class
})
public class HeronArticleV2Configuration {
}
