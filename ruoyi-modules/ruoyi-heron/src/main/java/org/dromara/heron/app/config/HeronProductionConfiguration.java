package org.dromara.heron.app.config;

import org.dromara.heron.config.properties.HeronCrawl4aiProperties;
import org.dromara.heron.config.properties.HeronFirecrawlProperties;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.config.properties.HeronProductionWorkerProperties;
import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.common.core.factory.YmlPropertySourceFactory;
import org.dromara.heron.content.research.agentscope.agent.DirectorRepairAgent;
import org.dromara.heron.content.research.agentscope.agent.ShotDirectorAgent;
import org.dromara.heron.api.IProductionExecutionService;
import org.dromara.heron.api.IMediaAssetService;
import org.dromara.heron.api.IProductionPipeline;
import org.dromara.heron.api.NewsScriptAuthor;
import org.dromara.heron.video.evidence.dataset.DatasetFetchService;
import org.dromara.heron.video.evidence.dataset.DatasetRouter;
import org.dromara.heron.video.evidence.dataset.DatasetScriptAuthor;
import org.dromara.heron.video.evidence.knowledge.KnowledgeScriptAuthor;
import org.dromara.heron.kernel.support.ModelPriceConfig;
import org.dromara.heron.content.source.NewsSourceFetcher;
import org.dromara.heron.content.research.EditorialReviewer;
import org.dromara.heron.video.pipeline.FrozenContextService;
import org.dromara.heron.video.pipeline.NewsProductionPipeline;
import org.dromara.heron.kernel.artifact.ProductionArtifactCleanupRunner;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import org.dromara.heron.kernel.support.ProductionProcessService;
import org.dromara.heron.kernel.run.ProductionRecoveryService;
import org.dromara.heron.kernel.schedule.HeronScheduleRegistry;
import org.dromara.heron.kernel.execution.ProductionRunner;
import org.dromara.heron.kernel.execution.ProductionWorkerExecutor;
import org.dromara.heron.kernel.execution.DagRunWorker;
import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.kernel.execution.ProductionExecutorStatusReporter;
import org.dromara.heron.video.pipeline.ReferenceCardService;
import org.dromara.heron.kernel.support.ProductionUsageService;
import org.dromara.heron.video.quality.QualityReviewer;
import org.dromara.system.api.ConfigService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.core.env.Environment;

/**
 * 模块内配置入口，不改动基座 application 配置。
 */
@Configuration
@EnableConfigurationProperties({HeronProductionProperties.class, HeronProductionWorkerProperties.class,
    HeronFirecrawlProperties.class, HeronCrawl4aiProperties.class})
@PropertySource(value = "classpath:heron-production.yml", factory = YmlPropertySourceFactory.class)
public class HeronProductionConfiguration {

    /**
     * 单价与单次 run 上限的唯一读入口：成本概览（读侧折算）与执行闸（写侧上限）共用一份，
     * 免得两处各读一遍 sys_config 后口径漂移。
     */
    @Bean
    public ModelPriceConfig modelPriceConfig(ConfigService config, Environment environment) {
        return ModelPriceConfig.of(config, environment);
    }

    @Bean
    public ProductionArtifactCleanupRunner productionArtifactCleanupRunner(ProductionArtifactService artifacts,
                                                                             HeronScheduleRegistry schedule) {
        return new ProductionArtifactCleanupRunner(artifacts, schedule);
    }

    /** 执行器关闭时启动期显式告警并报真实待执行计数；本身不受 worker/dag 开关条件约束。 */
    @Bean
    public ProductionExecutorStatusReporter productionExecutorStatusReporter(HeronProductionProperties properties,
                                                                               HeronProductionTaskMapper taskMapper) {
        return new ProductionExecutorStatusReporter(properties, taskMapper);
    }

    @Bean
    @ConditionalOnProperty(prefix = "heron.vibe", name = "pipeline-enabled", havingValue = "true")
    public NewsProductionPipeline videoDelivery(@Qualifier("newsModelScriptAuthor") NewsScriptAuthor author,
                                                         KnowledgeScriptAuthor knowledgeAuthor,
                                                         ProductionProcessService processes,
                                                         ProductionArtifactService artifacts,
                                                         HeronProductionProperties properties,
                                                         IProductionExecutionService execution,
                                                         DatasetRouter datasetRouter,
                                                         DatasetFetchService datasetFetch,
                                                         DatasetScriptAuthor datasetAuthor,
                                                         EditorialReviewer reviewer,
                                                         QualityReviewer qualityReviewer,
                                                         NewsSourceFetcher newsSourceFetcher,
                                                         FrozenContextService frozenContexts,
                                                         IMediaAssetService mediaAssets,
                                                         HeronNewsProperties newsProperties,
                                                         DirectorRepairAgent repairAgent,
                                                         ShotDirectorAgent shotDirector,
                                                         org.dromara.heron.video.pipeline.TreatmentDirector treatmentDirector,
                                                         org.dromara.heron.video.pipeline.BeatAnalysis beatAnalysis,
                                                         ReferenceCardService referenceCards,
                                                         org.dromara.heron.kernel.artifact.RunAssetResolver runAssetResolver) {
        NewsProductionPipeline pipeline = new NewsProductionPipeline(author, knowledgeAuthor, processes, artifacts,
            properties, execution::beginStage, datasetRouter, datasetFetch, datasetAuthor, reviewer, qualityReviewer,
            newsSourceFetcher, frozenContexts, mediaAssets, newsProperties, repairAgent, shotDirector, treatmentDirector,
            beatAnalysis, referenceCards);
        pipeline.setRunAssets(runAssetResolver);
        return pipeline;
    }

    /** 证据来源适配入口；新任务在创意引擎下走 {@link org.dromara.heron.domain.enums.ProductionBizType#vibe_video}，本 Bean 供历史队列排空。 */
    @Bean
    @ConditionalOnProperty(prefix = "heron.vibe", name = "pipeline-enabled", havingValue = "true")
    public IProductionPipeline newsExplainerPipeline(NewsProductionPipeline delivery) {
        return delivery.newsExplainer();
    }

    @Bean
    @ConditionalOnProperty(prefix = "heron.vibe", name = "pipeline-enabled", havingValue = "true")
    public IProductionPipeline dataBoardPipeline(NewsProductionPipeline delivery) {
        return delivery.dataBoard();
    }

    @Bean
    @ConditionalOnProperty(prefix = "heron.vibe", name = "pipeline-enabled", havingValue = "true")
    public IProductionPipeline trendInsightPipeline(NewsProductionPipeline delivery) {
        return delivery.trendInsight();
    }

    @Bean
    @ConditionalOnProperty(prefix = "heron.vibe", name = "pipeline-enabled", havingValue = "true")
    public IProductionPipeline knowledgeExplainerPipeline(NewsProductionPipeline delivery) {
        return delivery.knowledgeExplainer();
    }

    @Bean
    @ConditionalOnProperty(prefix = "heron.vibe", name = "pipeline-enabled", havingValue = "true")
    public IProductionPipeline vibeVideoPipeline(NewsProductionPipeline delivery) {
        return delivery.vibeVideo();
    }

    /** 两条生产 Worker 共享的工作执行器：线程模式与并发上限由 heron.production.worker.* 配置。 */
    @Bean
    public ProductionWorkerExecutor productionWorkerExecutor(HeronProductionWorkerProperties workerProperties) {
        return new ProductionWorkerExecutor(workerProperties);
    }

    @Bean
    @ConditionalOnProperty(prefix = "heron.production", name = "worker-enabled", havingValue = "true")
    public ProductionRunner productionRunner(ApplicationContext pipelines,
                                             IProductionExecutionService execution,
                                             ProductionProcessService processes,
                                             ProductionRecoveryService recovery,
                                             ProductionUsageService usage,
                                             ProductionArtifactService artifacts,
                                             HeronProductionProperties properties,
                                             HeronScheduleRegistry schedule,
                                             ProductionWorkerExecutor workerExecutor) {
        return new ProductionRunner(pipelines, execution, processes, recovery, usage, artifacts, schedule,
            properties.isDagEnabled(), workerExecutor);
    }

    /** 阶段执行器路由表；不随 DAG 开关条件化，执行器重叠在任何部署下都启动失败。 */
    @Bean
    public org.dromara.heron.kernel.execution.StageExecutorRegistry stageExecutorRegistry(
        org.springframework.beans.factory.ObjectProvider<org.dromara.heron.api.IProductionStageExecutor> executors) {
        return new org.dromara.heron.kernel.execution.StageExecutorRegistry(executors.orderedStream().toList());
    }

    @Bean
    @Conditional(DagWorkerEnabledCondition.class)
    public DagRunWorker dagRunWorker(ApplicationContext pipelines,
                                     org.dromara.heron.kernel.execution.StageExecutorRegistry stageExecutors,
                                     IProductionExecutionService execution,
                                     ProductionProcessService processes,
                                     ProductionRecoveryService recovery,
                                     ProductionUsageService usage,
                                     ProductionArtifactService artifacts,
                                     IRunTaskService runTasks,
                                     org.dromara.heron.kernel.run.RunCompletionService completion,
                                     org.dromara.heron.kernel.run.RunFailureService failure,
                                     org.dromara.heron.kernel.run.StageOutputCache stageCache,
                                     HeronScheduleRegistry schedule,
                                     ProductionWorkerExecutor workerExecutor) {
        return new DagRunWorker(pipelines, stageExecutors, execution, processes, recovery, usage, artifacts, runTasks,
            completion, failure, stageCache, schedule, workerExecutor);
    }
}
