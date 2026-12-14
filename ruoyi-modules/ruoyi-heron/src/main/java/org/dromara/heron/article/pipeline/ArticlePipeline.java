package org.dromara.heron.article.pipeline;

import lombok.RequiredArgsConstructor;
import org.dromara.heron.api.IProductionPipeline;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 图文 V3 流水线 Bean。
 *
 * <p>正式执行走 DAG Worker 的六阶段执行；本 Bean 只保留整条执行的兜底能力，
 * 便于测试和“一次性重跑”场景，不参与正常任务推进。
 */
@Component("articlePipeline")
@RequiredArgsConstructor
public class ArticlePipeline implements IProductionPipeline {

    private static final List<String> NODES = List.of(
        ArticleStageService.NODE_RESEARCH,
        ArticleStageService.NODE_PLAN,
        ArticleStageService.NODE_DRAFT,
        ArticleStageService.NODE_VISUAL,
        ArticleStageService.NODE_AUDIT,
        ArticleStageService.NODE_FREEZE);

    private final ArticleStageService stages;

    @Override
    public ProductionResultVo execute(ProductionRunVo run) {
        if (run.inputJson() == null || run.inputJson().isBlank()) {
            throw new HeronBusinessException(409, "article_v3_input_missing", "图文 V3 缺少冻结输入");
        }
        String input = run.inputJson();
        ProductionResultVo last = null;
        for (String node : NODES) {
            last = stages.executeStage(run, node, input);
            input = last.stateJson();
        }
        return last;
    }
}
