package org.dromara.heron.article.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.util.HashSet;
import java.util.Set;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.strategy.ArticleTopicStrategy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Prompt Golden：课程化验证 12 种题材 + 回退样例的分类/格式路由，以及策划/写作/审稿提示词真正携带
 * 题材策略与格式契约（不是只换一个 ID）。
 */
class ArticlePromptGoldenTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static JsonNode cases() {
        try (InputStream stream = ArticlePromptGoldenTest.class.getResourceAsStream(
            "/prompt-golden/article-topic-cases.json")) {
            if (stream == null) throw new IllegalStateException("缺少 golden 路由数据集");
            return JSON.readTree(stream);
        } catch (Exception e) {
            throw new IllegalStateException("golden 路由数据集不可读", e);
        }
    }

    @Test
    @DisplayName("Golden 路由：已登记题材与回退样例按标题/来源稳定命中题材与格式")
    void goldenRoutingStable() {
        JsonNode root = cases();
        Set<String> topics = new HashSet<>();
        for (JsonNode item : root.path("cases")) {
            String title = item.path("title").asString();
            String sourceType = item.path("sourceType").asString();
            ArticleTopicStrategy.Selection selection = ArticleTopicStrategy.resolve(null, title, null, sourceType);
            assertEquals(item.path("expectedTopic").asString(), selection.topicId(),
                item.path("id").asString() + " → " + selection.reason());
            assertEquals("auto", selection.topicSource());
            assertTrue(selection.confidence() > 0.3 && selection.confidence() <= 0.95);
            assertFalse(selection.reason().isBlank());
            String format = ArticleTopicStrategy.preferredFormat(selection.topicId(),
                "standard");
            assertEquals(item.path("expectedFormat").asString(), format, item.path("id").asString());
            topics.add(selection.topicId());
        }
        // 12 种题材全部被 golden 集合覆盖，防止新增/改名后样例悄悄失效。
        for (ArticleTopicStrategy strategy : ArticleTopicStrategy.all()) {
            assertTrue(topics.contains(strategy.id()), "golden 未覆盖题材 " + strategy.id());
        }
    }

    @Test
    @DisplayName("Prompt 契约：策划输入真正携带题材策略字段与格式约束")
    void planInputCarriesTopicStrategyAndFormat() {
        for (ArticleTopicStrategy strategy : ArticleTopicStrategy.all()) {
            ArticleFormatProfile format = ArticleFormatProfile.resolve(
                ArticleTopicStrategy.preferredFormat(strategy.id(), "standard"));
            String prompt = ArticlePrompts.planInput("标题", "正文语料", null, null, null, format, strategy);
            JsonNode input = JSON.readTree(prompt);
            JsonNode strategyNode = input.path("topic_strategy");
            assertEquals(strategy.id(), strategyNode.path("id").asString());
            assertEquals(strategy.editorialGoal(), strategyNode.path("editorial_goal").asString());
            assertEquals(strategy.reader(), strategyNode.path("reader").asString());
            assertEquals(strategy.narrative(), strategyNode.path("narrative").asString());
            assertEquals(strategy.evidence(), strategyNode.path("evidence").asString());
            assertEquals(strategy.images(), strategyNode.path("images").asString());
            assertEquals(strategy.forbidden().size(), strategyNode.path("forbidden").size());
            assertEquals(strategy.qualityDimensions().size(), strategyNode.path("quality_dimensions").size());
            if (!format.isDefault()) {
                JsonNode shape = input.path("format");
                assertEquals(format.id(), shape.path("id").asString());
                assertEquals(format.narrative(), shape.path("narrative").asString());
                assertTrue(shape.path("skeletons").size() >= 1);
            }
        }
    }

    @Test
    @DisplayName("Prompt 契约：每个格式都有独立 rubric，写作与审稿提示词体现格式差异")
    void formatPromptsAndRubricsDiffer() {
        Set<String> rubrics = new HashSet<>();
        Set<String> formatBlocks = new HashSet<>();
        for (String id : ArticleFormatProfile.ids()) {
            ArticleFormatProfile profile = ArticleFormatProfile.resolve(id);
            String rubric = ArticlePrompts.REVIEW_RUBRICS.get(id);
            assertTrue(rubric != null && rubric.strip().length() > 80, "缺少格式 rubric：" + id);
            rubrics.add(rubric.strip());
            String aware = ArticlePrompts.formatAware("base", profile);
            if (!profile.isDefault()) {
                assertTrue(aware.contains(profile.id()) && aware.contains(profile.narrative()), "格式说明未注入：" + id);
                assertTrue(aware.contains(String.valueOf(profile.minBody()) + "-" + profile.maxBody()));
                formatBlocks.add(aware);
            }
            String review = ArticlePrompts.reviewSystem(profile);
            assertTrue(review.contains(rubric.strip()), "审稿提示词未带格式 rubric：" + id);
        }
        assertEquals(ArticleFormatProfile.ids().size(), rubrics.size(), "不同格式 rubric 不应雷同");
        assertEquals(ArticleFormatProfile.ids().size() - 1, formatBlocks.size(), "不同格式的提示词块应可区分");
        assertTrue(ArticlePrompts.auditPromptVersion().matches("[0-9a-f]{16}"));
        assertTrue(ArticlePrompts.draftPromptVersion().matches("[0-9a-f]{16}"));
    }
}
