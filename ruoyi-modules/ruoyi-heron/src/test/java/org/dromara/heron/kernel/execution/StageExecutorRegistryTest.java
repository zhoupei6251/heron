package org.dromara.heron.kernel.execution;

import org.dromara.heron.api.IProductionStageExecutor;
import org.dromara.heron.article.pipeline.ArticleStageExecutor;
import org.dromara.heron.article.pipeline.ArticleStageService;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.video.pipeline.VideoProductionPipeline;
import org.dromara.heron.video.pipeline.VideoStageExecutor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 阶段执行器路由：每个已接入的业务类型恰好一个执行器，重叠在构造期失败。
 */
@DisplayName("阶段执行器路由与重叠校验")
class StageExecutorRegistryTest {

    @SuppressWarnings("unchecked")
    private static StageExecutorRegistry realLines() {
        return new StageExecutorRegistry(List.of(
            new ArticleStageExecutor(mock(ObjectProvider.class)),
            new VideoStageExecutor(mock(ObjectProvider.class))));
    }

    @Test
    @DisplayName("视频各证据来源与创意队列都路由到视频执行器")
    void videoLanesRouteToVideoExecutor() {
        StageExecutorRegistry registry = realLines();
        for (ProductionBizType lane : ProductionBizType.videoLanes()) {
            assertInstanceOf(VideoStageExecutor.class, registry.find(lane).orElseThrow(), lane.name());
        }
    }

    @Test
    @DisplayName("article_line 路由到图文执行器，且要求直接上游映射")
    void articleRoutesToArticleExecutor() {
        IProductionStageExecutor executor = realLines().find(ProductionBizType.article_line).orElseThrow();
        assertInstanceOf(ArticleStageExecutor.class, executor);
        assertTrue(executor.needsUpstreamMap());
    }

    @Test
    @DisplayName("music_video 没有执行器，交由 Worker 按 pipeline_unavailable 拒绝")
    void musicVideoHasNoExecutor() {
        assertTrue(realLines().find(ProductionBizType.music_video).isEmpty());
    }

    @Test
    @DisplayName("除 music_video 外每个业务类型都已接入阶段执行：新增枚举值忘接执行器会在这里红")
    void everyWiredLaneHasExecutor() {
        StageExecutorRegistry registry = realLines();
        for (ProductionBizType type : ProductionBizType.values()) {
            if (type == ProductionBizType.music_video) {
                continue;
            }
            assertTrue(registry.find(type).isPresent(), type.name());
        }
    }

    @Test
    @DisplayName("两个执行器认领同一业务类型时构造失败，错误信息点名双方")
    void overlappingExecutorsFailFast() {
        IllegalStateException failure = assertThrows(IllegalStateException.class,
            () -> new StageExecutorRegistry(List.of(realLines().find(ProductionBizType.article_line).orElseThrow(),
                new GreedyExecutor())));
        assertTrue(failure.getMessage().contains("article_line"), failure.getMessage());
        assertTrue(failure.getMessage().contains(GreedyExecutor.class.getName()), failure.getMessage());
    }

    @Test
    @DisplayName("只有视频执行器声明 FINALIZE 为终结节点")
    void onlyVideoFinalizesOnFinalizeNode() {
        StageExecutorRegistry registry = realLines();
        assertTrue(registry.find(ProductionBizType.vibe_video).orElseThrow()
            .finalizesRun(org.dromara.heron.video.pipeline.VibeStageOrchestrator.FINALIZE));
        assertFalse(registry.find(ProductionBizType.article_line).orElseThrow()
            .finalizesRun(org.dromara.heron.video.pipeline.VibeStageOrchestrator.FINALIZE));
    }

    /** 认领所有类型的执行器，只用于制造重叠。 */
    private static final class GreedyExecutor implements IProductionStageExecutor {
        @Override
        public boolean supports(ProductionBizType bizType) {
            return true;
        }

        @Override
        public boolean needsUpstreamMap() {
            return false;
        }

        @Override
        public ProductionResultVo executeStage(ProductionRunVo run, String nodeKey, String inputJson) {
            throw new UnsupportedOperationException();
        }
    }

    /** 编译期锚点：确认测试引用的委托目标类型存在。 */
    @SuppressWarnings("unused")
    private static final Class<?>[] DELEGATES = {ArticleStageService.class, VideoProductionPipeline.class};
}
