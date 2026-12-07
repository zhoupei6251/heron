package org.dromara.heron.kernel.run;

import org.dromara.heron.domain.enums.ProductionBizType;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 图文共享执行计划（过渡版 {@code article-v3/1}）。
 *
 * <p>三个节点都对应真实工作，不再在生成结束后补写七条成功阶段：
 * <ul>
 *   <li>{@code research.fetch}：抓取并冻结来源正文；</li>
 *   <li>{@code content.generate}：策划、写稿、视觉、审核与编译；</li>
 *   <li>{@code bundle.assemble}：落项目版本、证据、Claim、视觉、审稿和冻结包。</li>
 * </ul>
 * 后续拆成七阶段时新增 {@code article-v3/2}，已创建的 Run 不改图。
 */
@Component
public class ArticleRunPlanProvider implements RunPlanProvider {

    public static final String GRAPH_VERSION = "article-v3/1";
    public static final String NODE_RESEARCH = "research.fetch";
    public static final String NODE_CONTENT = "content.generate";
    public static final String NODE_ASSEMBLE = "bundle.assemble";

    private static final List<RunNodeSpec> NODES = List.of(
        new RunNodeSpec(NODE_RESEARCH, "article_research", "JAVA", "article.research.fetch", List.of()),
        new RunNodeSpec(NODE_CONTENT, "article_content", "JAVA", "article.content.generate",
            List.of(NODE_RESEARCH)),
        new RunNodeSpec(NODE_ASSEMBLE, "article_assemble", "JAVA", "article.bundle.assemble",
            List.of(NODE_CONTENT))
    );

    @Override
    public ProductionBizType bizType() {
        return ProductionBizType.article_v3;
    }

    @Override
    public RunPlan plan(RunPlanningContext context) {
        return new RunPlan(GRAPH_VERSION, NODES);
    }
}
