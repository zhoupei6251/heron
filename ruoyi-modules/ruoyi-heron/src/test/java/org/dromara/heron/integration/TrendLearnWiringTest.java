package org.dromara.heron.integration;

import org.dromara.heron.content.research.agentscope.toolkit.TrendLearnTools;
import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.persistence.mapper.HeronAgentToolCallMapper;
import org.dromara.heron.persistence.mapper.HeronReferenceCardMapper;
import org.dromara.heron.persistence.mapper.HeronTrendVideoMapper;
import org.dromara.heron.persistence.mapper.TrendLearnOssMapper;
import org.dromara.heron.video.media.ReferenceVideoDownloader;
import org.dromara.heron.studio.production.ReferenceCardService;
import org.dromara.heron.video.evidence.trend.TrendLearnDocuments;
import org.dromara.heron.video.evidence.trend.TrendLearnService;
import org.dromara.heron.video.evidence.trend.TrendLearnStorage;
import org.dromara.heron.content.research.agentscope.agent.TrendLearningAgent;
import org.dromara.heron.video.evidence.trend.TrendVideoDecomposer;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.dromara.system.api.OssService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class TrendLearnWiringTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withUserConfiguration(TrendLearnService.class, TrendLearningAgent.class, TrendLearnStorage.class,
            TrendVideoDecomposer.class, TrendLearnDocuments.class, ReferenceCardService.class)
        .withBean(HeronReferenceCardMapper.class, () -> mock(HeronReferenceCardMapper.class))
        .withBean(TransactionTemplate.class, () -> new TransactionTemplate(mock(PlatformTransactionManager.class)))
        .withBean(HeronTrendVideoMapper.class, () -> mock(HeronTrendVideoMapper.class))
        .withBean(HeronAgentToolCallMapper.class, () -> mock(HeronAgentToolCallMapper.class))
        .withBean(TrendLearnOssMapper.class, () -> mock(TrendLearnOssMapper.class))
        .withBean(OpenAiModelClient.class, () -> mock(OpenAiModelClient.class))
        .withBean(ReferenceVideoDownloader.class, () -> mock(ReferenceVideoDownloader.class))
        .withBean(OssService.class, () -> mock(OssService.class))
        .withBean(HeronNewsProperties.class, HeronNewsProperties::new)
        .withBean(HeronProductionProperties.class, HeronProductionProperties::new)
        .withBean(Clock.class, Clock::systemUTC);

    @Test
    void learningServicesWireWithoutTurningPerVideoToolsIntoBean() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(TrendLearnService.class)
                .hasSingleBean(TrendLearningAgent.class)
                .hasSingleBean(TrendLearnStorage.class)
                .hasSingleBean(TrendVideoDecomposer.class)
                .hasSingleBean(TrendLearnDocuments.class)
                .doesNotHaveBean(TrendLearnTools.class);
        });
    }
}
