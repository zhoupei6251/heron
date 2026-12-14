package org.dromara.heron.video.pipeline;

import org.dromara.heron.api.IProductionStageExecutor;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/**
 * Vibe 视频线的 DAG 阶段执行器，委托持有服务实例的 {@code videoDelivery}。
 *
 * <p>流水线在执行时才取，未就绪时由内核按 {@code pipeline_unavailable} 拒绝。
 */
@Component
public class VideoStageExecutor implements IProductionStageExecutor {

    private final ObjectProvider<VideoProductionPipeline> delivery;

    public VideoStageExecutor(@Qualifier("videoDelivery") ObjectProvider<VideoProductionPipeline> delivery) {
        this.delivery = delivery;
    }

    @Override
    public boolean supports(ProductionBizType bizType) {
        return ProductionBizType.videoLanes().contains(bizType);
    }

    /** Vibe 每个节点只有一个直接上游，交单上游 State 即可。 */
    @Override
    public boolean needsUpstreamMap() {
        return false;
    }

    @Override
    public ProductionResultVo executeStage(ProductionRunVo run, String nodeKey, String inputJson) {
        return delivery.getObject().executeStage(run, nodeKey, inputJson);
    }

    @Override
    public boolean finalizesRun(String nodeKey) {
        return VibeStageOrchestrator.FINALIZE.equals(nodeKey);
    }
}
