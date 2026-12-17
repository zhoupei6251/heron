package org.dromara.heron.kernel.run;

import org.dromara.heron.api.contract.RunPlan;
import org.dromara.heron.api.contract.RunNodeSpec;
import org.dromara.heron.config.properties.ArticlePipelineProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 图文共享执行计划。
 *
 * <p>{@code article-dag} 把原先集中在 {@code content.generate} 的工作拆成六个真实阶段：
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
 * 过渡图 {@code article-legacy} 仅用于兼容灰度期已在途的任务。
 */
@Component
public class ArticleRunPlanProvider implements RunPlanProvider {

    public static final String LEGACY_GRAPH_VERSION = "article-legacy";
    public static final String GRAPH_VERSION = "article-dag";

    public static final String NODE_RESEARCH = "research.fetch";
    public static final String NODE_CONTENT = "content.generate";
    public static final String NODE_ASSEMBLE = "bundle.assemble";

    public static final String NODE_PLAN = "editorial.plan";
    public static final String NODE_DRAFT = "draft.compose";
    public static final String NODE_VISUAL = "visual.acquire";
    public static final String NODE_AUDIT = "quality.audit";
    public static final String NODE_FREEZE = "bundle.freeze";

    private static final List<RunNodeSpec> LEGACY_NODES = List.of(
        new RunNodeSpec(NODE_RESEARCH, "article_research", "JAVA", "article.research.fetch", List.of(),
            "研究取证", "抓取并冻结新闻正文与来源证据"),
        new RunNodeSpec(NODE_CONTENT, "article_content", "JAVA", "article.content.generate",
            List.of(NODE_RESEARCH), "内容生成", "在单节点内完成策划、初稿与配图"),
        new RunNodeSpec(NODE_ASSEMBLE, "article_assemble", "JAVA", "article.bundle.assemble",
            List.of(NODE_CONTENT), "组包", "生成旧版冻结包")
    );

    private static final List<RunNodeSpec> PRODUCTION_NODES = List.of(
        new RunNodeSpec(NODE_RESEARCH, "article_research", "JAVA", "article.research.fetch", List.of(),
            "研究取证", "抓取原文、冻结来源与证据快照"),
        new RunNodeSpec(NODE_PLAN, "article_plan", "JAVA", "article.editorial.plan",
            List.of(NODE_RESEARCH), "编辑策划", "决定角度、读者、标题候选与文章结构"),
        new RunNodeSpec(NODE_DRAFT, "article_draft", "JAVA", "article.draft.compose",
            List.of(NODE_PLAN), "初稿撰写", "生成结构化正文并执行结构检查"),
        new RunNodeSpec(NODE_VISUAL, "article_visual", "JAVA", "article.visual.acquire",
            List.of(NODE_DRAFT), "视觉素材", "按段落视觉意图检索并冻结候选图"),
        new RunNodeSpec(NODE_AUDIT, "article_quality_audit", "JAVA", "article.quality.audit",
            List.of(NODE_VISUAL), "质量审核", "事实、编辑、语义 Claim 复核与定向修复"),
        new RunNodeSpec(NODE_FREEZE, "article_freeze", "JAVA", "article.bundle.freeze",
            List.of(NODE_AUDIT), "冻结版本", "创建正式版本、审稿记录、视觉槽位与交付包")
    );

    private final ArticlePipelineProperties policy;

    public ArticleRunPlanProvider(ArticlePipelineProperties policy) {
        this.policy = policy;
    }

    @Override
    public ProductionBizType bizType() {
        return ProductionBizType.article_line;
    }

    @Override
    public RunPlan plan(RunPlanningContext context) {
        String requested = context == null ? null : context.graphVersion();
        if (LEGACY_GRAPH_VERSION.equals(requested)) {
            return new RunPlan(LEGACY_GRAPH_VERSION, LEGACY_NODES);
        }
        if (GRAPH_VERSION.equals(requested)) {
            return new RunPlan(GRAPH_VERSION, PRODUCTION_NODES);
        }
        if (requested != null && !requested.isBlank()) {
            throw new HeronBusinessException(409, "run_graph_version_unknown",
                "图文 Run 使用未知图版本：" + requested);
        }
        String configured = policy == null ? GRAPH_VERSION : policy.getGraphVersion();
        if (configured == null || configured.isBlank()) {
            configured = GRAPH_VERSION;
        }
        if (LEGACY_GRAPH_VERSION.equalsIgnoreCase(configured)) {
            // 只有新 Run 才能被部署配置降级到过渡图；已有 Run 仍按自身 graph_version 恢复。
            return new RunPlan(LEGACY_GRAPH_VERSION, LEGACY_NODES);
        }
        if (GRAPH_VERSION.equalsIgnoreCase(configured)) {
            return new RunPlan(GRAPH_VERSION, PRODUCTION_NODES);
        }
        throw new HeronBusinessException(409, "run_graph_version_unknown",
            "图文新 Run 配置了未知图版本：" + configured);
    }
}
