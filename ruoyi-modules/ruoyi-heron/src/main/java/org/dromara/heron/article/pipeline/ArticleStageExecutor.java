package org.dromara.heron.article.pipeline;

import org.dromara.heron.api.IProductionStageExecutor;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 图文线的 DAG 阶段执行器。
 *
 * <p>阶段服务在执行时才取，未就绪时由内核按 {@code pipeline_unavailable} 拒绝。
 */
@Component
public class ArticleStageExecutor implements IProductionStageExecutor {

    private final ObjectProvider<ArticleV3StageService> stages;

    public ArticleStageExecutor(ObjectProvider<ArticleV3StageService> stages) {
        this.stages = stages;
    }

    @Override
    public boolean supports(ProductionBizType bizType) {
        return bizType == ProductionBizType.article_v3;
    }

    /** 图文节点需要“直接上游键 → 输出”的完整映射，不能把单上游状态压成一个 State。 */
    @Override
    public boolean needsUpstreamMap() {
        return true;
    }

    @Override
    public ProductionResultVo executeStage(ProductionRunVo run, String nodeKey, String inputJson) {
        return stages.getObject().executeStage(run, nodeKey, inputJson);
    }
}
