package org.dromara.heron.article.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 最小修订稿回归：修订只能改正文，不能换掉已冻结的标题/卡片/视觉意图；形状区间按卡数收窄。
 */
@DisplayName("图文最小修订稿：归一化与形状区间")
class ArticleDraftRevisionRegressionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static ObjectNode deepPlan(int cards) {
        ObjectNode plan = JSON.createObjectNode().put("body_target", 2400).put("ending_question", "结尾问题？");
        var evidence = plan.putArray("evidence_cards");
        for (int i = 0; i < cards; i++) evidence.addObject().put("quote", "引文" + i);
        plan.putArray("image_intents").addObject().put("section", 1).put("query", "server room")
            .put("image_role", "scene").put("visual_kind", "chart").put("caption_hint", "单次请求计价示意");
        return plan;
    }

    @Test
    @DisplayName("段数变化时按 proposed 的段与卡重建，标题沿用原稿并补回冻结视觉意图")
    void changedShapeKeepsFrozenTitleAndPlannedImageIntent() {
        var plan = deepPlan(2);
        var planned = new ArticleAutoContent.PlanStage(plan, null, "", "原文", "原文",
            ArticleFormatProfile.resolve("deep-explainer"));
        ObjectNode original = (ObjectNode) JSON.readTree("""
            {"title":"原稿标题保持不变","category":"technology","title_formula":"数字清单","hook_type":"fact",
             "paragraphs":[
               {"card":1,"text":"旧第一段","image_query":"server room","image_role":"scene","visual_title":"原视觉"},
               {"card":1,"text":"旧第二段","image_query":"server room"},
               {"card":2,"text":"旧第三段"},
               {"card":2,"text":"旧第四段"}]}""");
        ObjectNode proposed = (ObjectNode) JSON.readTree("""
            {"title":"模型擅自改标题","paragraphs":[
               {"card":1,"text":"新第一段"},
               {"card":1,"text":"新一段补充"},
               {"card":2,"text":"新第二段","image_query":"hacked query"}]}""");

        JsonNode revised = ArticleDrafter.normalizeRevision(proposed, original, planned,
            ArticleFormatProfile.resolve("deep-explainer"));

        assertEquals("原稿标题保持不变", revised.path("title").asString());
        assertEquals("technology", revised.path("category").asString());
        assertEquals(3, revised.path("paragraphs").size());
        assertEquals("新第一段", revised.path("paragraphs").get(0).path("text").asString());
        assertEquals("server room", revised.path("paragraphs").get(0).path("image_query").asString());
        assertEquals("scene", revised.path("paragraphs").get(0).path("image_role").asString());
        assertEquals("单次请求计价示意", revised.path("paragraphs").get(0).path("visual_title").asString());
        assertEquals("chart", revised.path("paragraphs").get(0).path("visual_kind").asString());
        assertEquals("新一段补充", revised.path("paragraphs").get(1).path("text").asString());
        assertFalse(revised.path("paragraphs").get(1).has("image_query"),
            "同一张卡的第二段不能重复挂同一张示意图");
        assertEquals("新第二段", revised.path("paragraphs").get(2).path("text").asString());
        assertFalse(revised.path("paragraphs").get(2).has("image_query"));
    }

    @Test
    @DisplayName("漏掉证据卡覆盖时直接拒绝修订稿")
    void missingCardCoverageIsRejected() {
        var plan = deepPlan(3);
        var planned = new ArticleAutoContent.PlanStage(plan, null, "", "原文", "原文",
            ArticleFormatProfile.resolve("deep-explainer"));
        ObjectNode original = (ObjectNode) JSON.readTree("""
            {"title":"原稿标题","paragraphs":[
              {"card":1,"text":"旧一"},{"card":2,"text":"旧二"},{"card":3,"text":"旧三"}]}""");
        ObjectNode proposed = (ObjectNode) JSON.readTree("""
            {"paragraphs":[{"card":1,"text":"新一"},{"card":2,"text":"新二"}]}""");

        var error = org.junit.jupiter.api.Assertions.assertThrows(
            org.dromara.heron.domain.HeronBusinessException.class,
            () -> ArticleDrafter.normalizeRevision(proposed, original, planned,
                ArticleFormatProfile.resolve("deep-explainer")));
        assertEquals("article_auto_contract", error.getCode());
        assertTrue(error.getMessage().contains("证据卡"));
    }

    @Test
    @DisplayName("深读形状区间随卡数收窄：10 卡时下限 10 段而非格式原始 18 段")
    void shapeNarrowsParagraphFloorByCardCount() {
        var planned = new ArticleAutoContent.PlanStage(deepPlan(10), null, "", "原文", "原文",
            ArticleFormatProfile.resolve("deep-explainer"));

        Map<String, Object> shape = ArticleDrafter.shape(planned);

        assertEquals(10, shape.get("paragraphs_min"));
        assertEquals(30, shape.get("paragraphs_max"));
        assertEquals(1920, shape.get("body_min"));
        assertEquals(2880, shape.get("body_max"));
        assertEquals(10, shape.get("cards"));
    }
}
