package org.dromara.heron.app.config;

import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.config.properties.HeronPublishProperties;
import org.dromara.heron.config.properties.HeronVibeProperties;
import org.dromara.heron.api.INewsSourceService;
import org.dromara.heron.content.source.ApacheNewsTransport;
import org.dromara.heron.content.research.DataOpportunityRunner;
import org.dromara.heron.content.research.DataOpportunityService;
import org.dromara.heron.studio.production.NewsAutoRunner;
import org.dromara.heron.studio.production.NewsAutoService;
import org.dromara.heron.studio.production.NewsCleanupRunner;
import org.dromara.heron.content.research.NewsSourceRunner;
import org.dromara.heron.studio.production.NewsWorkServiceImpl;
import org.dromara.heron.content.trend.TrendCollectRunner;
import org.dromara.heron.content.trend.TrendCollectService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ScheduledExecutorService;

/**
 * 新闻来源采集装配。allowed-hosts 与开关只来自部署配置，默认空清单意味着没有任何来源可出网。
 */
@Configuration
@EnableConfigurationProperties({HeronNewsProperties.class, HeronVibeProperties.class, HeronPublishProperties.class})
public class HeronNewsConfiguration {

    @Bean
    public ApacheNewsTransport apacheNewsTransport() {
        return new ApacheNewsTransport();
    }

    @Bean
    @ConditionalOnProperty(prefix = "heron.news.collection", name = "enabled", havingValue = "true")
    public NewsSourceRunner newsSourceRunner(INewsSourceService sources,
                                            @Qualifier("scheduledExecutorService") ScheduledExecutorService scheduler) {
        return new NewsSourceRunner(sources, scheduler);
    }

    /** Vibe 自动产出只在部署显式打开时装配；自动发布走库存择优，不再旁路直发。 */
    @Bean
    @ConditionalOnProperty(prefix = "heron.vibe.auto", name = "enabled", havingValue = "true")
    public NewsAutoRunner newsAutoRunner(NewsAutoService auto, HeronVibeProperties vibe,
                                         org.dromara.heron.distribution.publish.PublishScheduler publisher,
                                         @Qualifier("scheduledExecutorService") ScheduledExecutorService scheduler) {
        return new NewsAutoRunner(auto, vibe, publisher, scheduler);
    }

    /** 数据机会分析同样只在显式打开时装配：第一步不接入生产，默认不跑。 */
    @Bean
    @ConditionalOnProperty(prefix = "heron.news.collection", name = "data-analysis-enabled", havingValue = "true")
    public DataOpportunityRunner dataOpportunityRunner(DataOpportunityService opportunities, HeronNewsProperties news,
                                                       @Qualifier("scheduledExecutorService") ScheduledExecutorService scheduler) {
        return new DataOpportunityRunner(opportunities, news, scheduler);
    }

    /** 成片本地副本保留 15 天，到期定时清理；清理自带发布保护与 .keep，无需额外开关。 */
    @Bean
    public NewsCleanupRunner newsCleanupRunner(NewsWorkServiceImpl maintenance,
                                               @Qualifier("scheduledExecutorService") ScheduledExecutorService scheduler) {
        return new NewsCleanupRunner(maintenance, scheduler);
    }

    /** 抖音热点采集只在显式打开时装配：默认不出网、不占浏览器。 */
    @Bean
    @ConditionalOnProperty(prefix = "heron.news.collection", name = "trend-enabled", havingValue = "true")
    public TrendCollectRunner trendCollectRunner(TrendCollectService collect, HeronNewsProperties news,
                                                 @Qualifier("scheduledExecutorService") ScheduledExecutorService scheduler) {
        return new TrendCollectRunner(collect, news, scheduler);
    }
}
