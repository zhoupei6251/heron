package org.dromara.heron.app.config;

import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.config.properties.HeronNetworkProperties;
import org.dromara.heron.config.properties.HeronPublishProperties;
import org.dromara.heron.config.properties.HeronVibeProperties;
import org.dromara.heron.api.INewsSourceService;
import org.dromara.heron.intake.source.ApacheNewsTransport;
import org.dromara.heron.video.evidence.dataset.DataOpportunityRunner;
import org.dromara.heron.video.evidence.dataset.DataOpportunityService;
import org.dromara.heron.video.pipeline.VideoAutoRunner;
import org.dromara.heron.video.pipeline.VideoAutoService;
import org.dromara.heron.video.pipeline.VideoCleanupRunner;
import org.dromara.heron.intake.research.NewsSourceRunner;
import org.dromara.heron.video.pipeline.VideoWorkServiceImpl;
import org.dromara.heron.video.evidence.trend.TrendCollectRunner;
import org.dromara.heron.video.evidence.trend.TrendCollectService;
import org.dromara.heron.kernel.schedule.HeronScheduleRegistry;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 新闻来源采集装配。allowed-hosts 与开关只来自部署配置，默认空清单意味着没有任何来源可出网。
 */
@Configuration
@EnableConfigurationProperties({HeronNewsProperties.class, HeronNetworkProperties.class,
    HeronVibeProperties.class, HeronPublishProperties.class})
public class HeronNewsConfiguration {

    @Bean
    public ApacheNewsTransport apacheNewsTransport(HeronNetworkProperties network) {
        return new ApacheNewsTransport(network);
    }

    /** 启动时探测一次出网代理端口：失败只告警，代理域名不可达，其余域名照常直连。 */
    @Bean
    public ApplicationRunner networkProxyProbe(ApacheNewsTransport transport) {
        return args -> transport.probeProxy();
    }

    @Bean
    @ConditionalOnProperty(prefix = "heron.news.collection", name = "enabled", havingValue = "true")
    public NewsSourceRunner newsSourceRunner(INewsSourceService sources, HeronScheduleRegistry schedule) {
        return new NewsSourceRunner(sources, schedule);
    }

    /** Vibe 自动产出只在部署显式打开时装配；自动发布走库存择优，不再旁路直发。 */
    @Bean
    @ConditionalOnProperty(prefix = "heron.vibe.auto", name = "enabled", havingValue = "true")
    public VideoAutoRunner newsAutoRunner(VideoAutoService auto, HeronVibeProperties vibe,
                                         org.dromara.heron.distribution.publish.PublishScheduler publisher,
                                         HeronScheduleRegistry schedule) {
        return new VideoAutoRunner(auto, vibe, publisher, schedule);
    }

    /** 数据机会分析同样只在显式打开时装配：第一步不接入生产，默认不跑。 */
    @Bean
    @ConditionalOnProperty(prefix = "heron.news.collection", name = "data-analysis-enabled", havingValue = "true")
    public DataOpportunityRunner dataOpportunityRunner(DataOpportunityService opportunities, HeronNewsProperties news,
                                                       HeronScheduleRegistry schedule) {
        return new DataOpportunityRunner(opportunities, news, schedule);
    }

    /** 成片本地副本保留 15 天，到期定时清理；清理自带发布保护与 .keep，无需额外开关。 */
    @Bean
    public VideoCleanupRunner newsCleanupRunner(VideoWorkServiceImpl maintenance, HeronScheduleRegistry schedule) {
        return new VideoCleanupRunner(maintenance, schedule);
    }

    /** 抖音热点采集只在显式打开时装配：默认不出网、不占浏览器。 */
    @Bean
    @ConditionalOnProperty(prefix = "heron.news.collection", name = "trend-enabled", havingValue = "true")
    public TrendCollectRunner trendCollectRunner(TrendCollectService collect, HeronNewsProperties news,
                                                 HeronScheduleRegistry schedule) {
        return new TrendCollectRunner(collect, news, schedule);
    }
}
