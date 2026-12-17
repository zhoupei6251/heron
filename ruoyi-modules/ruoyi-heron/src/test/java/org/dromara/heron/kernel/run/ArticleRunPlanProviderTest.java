package org.dromara.heron.kernel.run;

import org.dromara.heron.api.contract.RunNodeSpec;
import org.dromara.heron.config.properties.ArticlePipelineProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 图文新图必须六阶段，旧 Run 必须按自身图版本恢复。 */
class ArticleRunPlanProviderTest {

    @Test
    void newRunsUseSixStageGraph() {
        var provider = new ArticleRunPlanProvider(new ArticlePipelineProperties());
        var plan = provider.plan(new RunPlanningContext(1L, 2L, "article_line", null, "{}", "hash"));

        assertThat(plan.graphVersion()).isEqualTo("article-dag");
        assertThat(plan.nodes()).extracting(RunNodeSpec::nodeKey).containsExactly(
            "research.fetch", "editorial.plan", "draft.compose", "visual.acquire",
            "quality.audit", "bundle.freeze");
        assertThat(plan.nodes()).allSatisfy(node -> assertThat(node.taskType()).isNotBlank());
        assertThat(plan.nodes()).extracting(RunNodeSpec::label).containsExactly(
            "研究取证", "编辑策划", "初稿撰写", "视觉素材", "质量审核", "冻结版本");
        assertThat(plan.nodes()).allSatisfy(node -> assertThat(node.description()).isNotBlank());
    }

    @Test
    void existingV1RunKeepsThreeNodeGraph() {
        var provider = new ArticleRunPlanProvider(new ArticlePipelineProperties());
        var plan = provider.plan(new RunPlanningContext(1L, 2L, "article_line", "article-legacy", "{}", "hash"));

        assertThat(plan.graphVersion()).isEqualTo("article-legacy");
        assertThat(plan.nodes()).extracting(RunNodeSpec::nodeKey).containsExactly(
            "research.fetch", "content.generate", "bundle.assemble");
    }

    @Test
    void deploymentCanRollbackOnlyNewRuns() {
        var properties = new ArticlePipelineProperties();
        properties.setGraphVersion("article-legacy");
        var provider = new ArticleRunPlanProvider(properties);

        assertThat(provider.plan(new RunPlanningContext(1L, 2L, "article_line", null, "{}", "hash"))
            .graphVersion()).isEqualTo("article-legacy");
        assertThat(provider.plan(new RunPlanningContext(1L, 2L, "article_line", "article-dag", "{}", "hash"))
            .graphVersion()).isEqualTo("article-dag");
    }

    @Test
    void unknownGraphVersionIsRejected() {
        var provider = new ArticleRunPlanProvider(new ArticlePipelineProperties());
        assertThatThrownBy(() -> provider.plan(new RunPlanningContext(1L, 2L, "article_line",
            "article-line/9", "{}", "hash")))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("article-line/9");
    }

    @Test
    void unknownConfiguredGraphVersionFailsFast() {
        var properties = new ArticlePipelineProperties();
        properties.setGraphVersion("article-line/two");
        var provider = new ArticleRunPlanProvider(properties);

        assertThatThrownBy(() -> provider.plan(new RunPlanningContext(1L, 2L, "article_line", null, "{}", "hash")))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("article-line/two");
    }
}
