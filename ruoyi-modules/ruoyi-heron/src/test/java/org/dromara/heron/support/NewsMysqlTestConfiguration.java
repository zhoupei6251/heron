package org.dromara.heron.support;

import org.dromara.common.core.utils.SpringUtils;
import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.config.properties.HeronPublishProperties;
import org.dromara.heron.config.properties.HeronVibeProperties;
import org.dromara.heron.content.research.NewsCandidateCollector;
import org.dromara.heron.studio.production.NewsProductionDomain;
import org.dromara.heron.content.source.NewsSourceFetcher;
import org.dromara.heron.content.research.NewsSourceServiceImpl;
import org.dromara.heron.studio.production.NewsWorkServiceImpl;
import org.dromara.heron.distribution.publish.SandboxPublishAdapter;
import org.dromara.heron.content.research.NewsMetricServiceImpl;
import org.dromara.heron.distribution.publish.NewsPublishAttempts;
import org.dromara.heron.distribution.publish.PublishInventoryService;
import org.dromara.heron.distribution.publish.PublishInventorySync;
import org.dromara.heron.video.quality.QualityFrameService;
import org.dromara.heron.video.evidence.dataset.DatasetFetchService;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

/** N1 独立装配：复用真实 MySQL 设施，按名字替换测试域，不用 @Primary 掩盖同名域。 */
@TestConfiguration
@org.springframework.transaction.annotation.EnableTransactionManagement(proxyTargetClass = true)
@Import({HeronMysqlTestConfiguration.class, NewsWorkServiceImpl.class, NewsSourceServiceImpl.class,
    NewsSourceFetcher.class, NewsCandidateCollector.class, SandboxPublishAdapter.class,
    NewsMetricServiceImpl.class, NewsPublishAttempts.class, PublishInventoryService.class,
    PublishInventorySync.class, QualityFrameService.class, DatasetFetchService.class, SpringUtils.class,
    org.dromara.heron.studio.production.FrozenContextService.class,
    org.dromara.heron.studio.production.FrozenArticleService.class,
    io.github.linpeilie.mapstruct.MapstructAutoConfiguration.class})
public class NewsMysqlTestConfiguration {
    @Bean
    static BeanFactoryPostProcessor newsDomainBinding() {
        return factory -> {
            BeanDefinitionRegistry registry = (BeanDefinitionRegistry) factory;
            registry.removeBeanDefinition("newsProductionDomain");
            registry.removeBeanDefinition("newsExplainerPipeline");
            RootBeanDefinition definition = new RootBeanDefinition(NewsProductionDomain.class);
            definition.setAutowireMode(AbstractBeanDefinition.AUTOWIRE_CONSTRUCTOR);
            registry.registerBeanDefinition("newsProductionDomain", definition);
        };
    }

    @Bean
    JsonMapper newsJsonMapper() {
        return JsonMapper.builder().build();
    }

    /** 采集夹具同时充当传输与解析器：来源采集只打到这里，不出网。 */
    @Bean
    HeronNewsTestFixtures heronNewsTestFixtures() {
        return new HeronNewsTestFixtures();
    }

    @Bean
    HeronNewsProperties heronNewsProperties() {
        HeronNewsProperties properties = new HeronNewsProperties();
        properties.setAllowedHosts(new ArrayList<>(List.of("feed.example.test", "other.example.test",
            "feed1.example.test", "feed2.example.test", "feed3.example.test", "feed4.example.test",
            "feed5.example.test", "feed6.example.test", "feed7.example.test")));
        return properties;
    }

    @Bean
    HeronVibeProperties heronVibeProperties() {
        return new HeronVibeProperties();
    }

    @Bean
    HeronPublishProperties heronPublishProperties() {
        return new HeronPublishProperties();
    }
}
