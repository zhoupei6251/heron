package org.dromara.heron.kernel.run;

import org.dromara.heron.config.properties.ArticleV3Properties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 图文共享执行计划。
 *
 * <p>{@code article-v3/2} 把原先集中在 {@code content.generate} 的工作拆成六个真实阶段：
 * <ul>
 *   <li>{@code research.fetch}：抓取并冻结来源正文；</li>
 *   <li>{@code editorial.plan}：选题判断、读者、角度、标题候选和结构；</li>
 *   <li>{@code draft.compose}：结构化初稿与结构闸；</li>
 *   <li>{@code visual.acquire}：按段落意图搜索并冻结候选图；</li>
 *   <li>{@code quality.audit}：事实/编辑审核、全量 Claim 复核、质量闸与定向修复；</li>
 *   <li>{@code bundle.freeze}：创建版本、证据、审稿、视觉槽位和冻结包。</li>
 * </ul>
 *
 * <p>已创建的 Run 永远按自身 {@code graph_version} 重建，不允许部署新图后改写旧 Run；
 * 过渡图 {@code article-v3/1} 仅用于兼容灰度期已在途的任务。
 */
@Component
public class ArticleRunPlanProvider implements RunPlanProvider {

    public static final String GRAPH_VERSION_V1 = "article-v3/1";
    public static final String GRAPH_VERSION = "article-v3/2";

    public static final String NODE_RESEARCH = "research.fetch";
    public static final String NODE_CONTENT = "content.generate";
    public static final String NODE_ASSEMBLE = "bundle.assemble";

    public static final String NODE_PLAN = "editorial.plan";
    public static final String NODE_DRAFT = "draft.compose";
    public static final String NODE_VISUAL = "visual.acquire";
    public static final String NODE_AUDIT = "quality.audit";
    public static final String NODE_FREEZE = "bundle.freeze";

    private static final List<RunNodeSpec> V1_NODES = List.of(
        new RunNodeSpec(NODE_RESEARCH, "article_research", "JAVA", "article.research.fetch", List.of()),
        new RunNodeSpec(NODE_CONTENT, "article_content", "JAVA", "article.content.generate",
            List.of(NODE_RESEARCH)),
        new RunNodeSpec(NODE_ASSEMBLE, "article_assemble", "JAVA", "article.bundle.assemble",
            List.of(NODE_CONTENT))
    );

    private static final List<RunNodeSpec> V2_NODES = List.of(
        new RunNodeSpec(NODE_RESEARCH, "article_research", "JAVA", "article.research.fetch", List.of()),
        new RunNodeSpec(NODE_PLAN, "article_plan", "JAVA", "article.editorial.plan",
            List.of(NODE_RESEARCH)),
        new RunNodeSpec(NODE_DRAFT, "article_draft", "JAVA", "article.draft.compose",
            List.of(NODE_PLAN)),
        new RunNodeSpec(NODE_VISUAL, "article_visual", "JAVA", "article.visual.acquire",
            List.of(NODE_DRAFT)),
        new RunNodeSpec(NODE_AUDIT, "article_quality_audit", "JAVA", "article.quality.audit",
            List.of(NODE_VISUAL)),
        new RunNodeSpec(NODE_FREEZE, "article_freeze", "JAVA", "article.bundle.freeze",
            List.of(NODE_AUDIT))
    );

    private final ArticleV3Properties policy;

    public ArticleRunPlanProvider(ArticleV3Properties policy) {
        this.policy = policy;
    }

    @Override
    public ProductionBizType bizType() {
        return ProductionBizType.article_v3;
    }

    @Override
    public RunPlan plan(RunPlanningContext context) {
        String requested = context == null ? null : context.graphVersion();
        if (GRAPH_VERSION_V1.equals(requested)) {
            return new RunPlan(GRAPH_VERSION_V1, V1_NODES);
        }
        if (GRAPH_VERSION.equals(requested)) {
            return new RunPlan(GRAPH_VERSION, V2_NODES);
        }
        if (requested != null && !requested.isBlank()) {
            throw new HeronBusinessException(409, "run_graph_version_unknown",
                "图文 Run 使用未知图版本：" + requested);
        }
        String configured = policy == null ? GRAPH_VERSION : policy.getGraphVersion();
        if (configured == null || configured.isBlank()) {
            configured = GRAPH_VERSION;
        }
        if (GRAPH_VERSION_V1.equalsIgnoreCase(configured)) {
            // 只有新 Run 才能被部署配置降级到过渡图；已有 Run 仍按自身 graph_version 恢复。
            return new RunPlan(GRAPH_VERSION_V1, V1_NODES);
        }
        if (GRAPH_VERSION.equalsIgnoreCase(configured)) {
            return new RunPlan(GRAPH_VERSION, V2_NODES);
        }
        throw new HeronBusinessException(409, "run_graph_version_unknown",
            "图文新 Run 配置了未知图版本：" + configured);
    }
}
