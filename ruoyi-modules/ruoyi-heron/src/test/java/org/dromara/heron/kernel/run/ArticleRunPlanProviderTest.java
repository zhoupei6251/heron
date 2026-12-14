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
        var plan = provider.plan(new RunPlanningContext(1L, 2L, "article_v3", null, "{}", "hash"));

        assertThat(plan.graphVersion()).isEqualTo("article-v3/2");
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
        var plan = provider.plan(new RunPlanningContext(1L, 2L, "article_v3", "article-v3/1", "{}", "hash"));

        assertThat(plan.graphVersion()).isEqualTo("article-v3/1");
        assertThat(plan.nodes()).extracting(RunNodeSpec::nodeKey).containsExactly(
            "research.fetch", "content.generate", "bundle.assemble");
    }

    @Test
    void deploymentCanRollbackOnlyNewRuns() {
        var properties = new ArticlePipelineProperties();
        properties.setGraphVersion("article-v3/1");
        var provider = new ArticleRunPlanProvider(properties);

        assertThat(provider.plan(new RunPlanningContext(1L, 2L, "article_v3", null, "{}", "hash"))
            .graphVersion()).isEqualTo("article-v3/1");
        assertThat(provider.plan(new RunPlanningContext(1L, 2L, "article_v3", "article-v3/2", "{}", "hash"))
            .graphVersion()).isEqualTo("article-v3/2");
    }

    @Test
    void unknownGraphVersionIsRejected() {
        var provider = new ArticleRunPlanProvider(new ArticlePipelineProperties());
        assertThatThrownBy(() -> provider.plan(new RunPlanningContext(1L, 2L, "article_v3",
            "article-v3/9", "{}", "hash")))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("article-v3/9");
    }

    @Test
    void unknownConfiguredGraphVersionFailsFast() {
        var properties = new ArticlePipelineProperties();
        properties.setGraphVersion("article-v3/two");
        var provider = new ArticleRunPlanProvider(properties);

        assertThatThrownBy(() -> provider.plan(new RunPlanningContext(1L, 2L, "article_v3", null, "{}", "hash")))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("article-v3/two");
    }
}
