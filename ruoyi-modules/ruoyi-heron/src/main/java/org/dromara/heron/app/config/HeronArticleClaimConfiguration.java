package org.dromara.heron.app.config;

import org.dromara.heron.config.properties.ArticleMetricProperties;
import org.dromara.heron.config.properties.ArticlePublishProperties;
import org.dromara.heron.config.properties.ArticleQualityProperties;
import org.dromara.heron.config.properties.ArticleRunProperties;
import org.dromara.heron.config.properties.ArticleClaimProperties;
import org.dromara.heron.config.properties.ArticlePipelineProperties;
import org.dromara.heron.config.properties.ArticleVisualProperties;
import org.dromara.heron.config.properties.TopicEngineProperties;
import org.dromara.heron.config.properties.TopicConsumerProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 图文 Claim 配置入口；每个前缀对应明确业务线。 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({
    TopicEngineProperties.class,
    TopicConsumerProperties.class,
    ArticleClaimProperties.class,
    ArticlePipelineProperties.class,
    ArticleRunProperties.class,
    ArticleVisualProperties.class,
    ArticlePublishProperties.class,
    ArticleQualityProperties.class,
    ArticleMetricProperties.class
})
public class HeronArticleClaimConfiguration {
}
