package org.dromara.heron.article.pipeline;

import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.kernel.illustration.style.StyleCardRegistry;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArticleVisualDirectionRegressionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String Q1 = "从 12 月 8 日起，桌面同步功能开始向 Windows 用户分批开放，首批覆盖 3 个地区。";
    private static final String Q2 = "设置页面会显示“可体验”状态，看不到这个状态，说明这一批还没有轮到。";
    private static final String SOURCE = Q1 + " " + Q2;

    private static ArticlePlanner planner() {
        return new ArticlePlanner(null, null, new StyleCardRegistry());
    }

    @Test
    void validPlanPassesAndFreezesSelectedStyleCardIntoConceptBrief() {
        var format = ArticleFormatProfile.standard();
        var plan = validPlan(format);

        planner().validatePlan(plan, SOURCE, format);
        var brief = plan.path("image_intents").get(0).path("illustration_brief");
        assertFalse(brief.has("style_card"));

        ArticlePlanner.freezeIllustrationBriefs(plan);

        assertEquals("plain-sketch", brief.path("style_card").asString());
        assertTrue(brief.path("seed").isIntegralNumber());
    }

    @Test
    void missingVisualDirectionIsRejected() {
        var plan = validPlan(ArticleFormatProfile.standard());
        plan.remove("visual_direction");

        var error = rejected(plan);

        assertEquals("article_auto_plan", error.getCode());
        assertTrue(error.getMessage().contains("article_visual_direction_invalid"), error.getMessage());
    }

    @Test
    void unknownCandidateStyleCardIsRejectedWithAvailableCards() {
        var plan = validPlan(ArticleFormatProfile.standard());
        ((ObjectNode) plan.path("visual_direction").path("candidates").get(0)).put("style_card", "ghost-style");

        var error = rejected(plan);

        assertTrue(error.getMessage().contains("article_visual_direction_style_card_unknown"), error.getMessage());
        assertTrue(error.getMessage().contains("plain-sketch"), error.getMessage());
    }

    @Test
    void duplicateCandidateStyleCardsAreRejected() {
        var plan = validPlan(ArticleFormatProfile.standard());
        ((ObjectNode) plan.path("visual_direction").path("candidates").get(1)).put("style_card", "plain-sketch");

        var error = rejected(plan);

        assertTrue(error.getMessage().contains("article_visual_direction_duplicate"), error.getMessage());
    }

    @Test
    void selectedMustBeOneOfTheCandidates() {
        var plan = validPlan(ArticleFormatProfile.standard());
        ((ObjectNode) plan.path("visual_direction")).put("selected", "warm-watercolor");

        var error = rejected(plan);

        assertTrue(error.getMessage().contains("article_visual_direction_selected_invalid"), error.getMessage());
    }

    @Test
    void candidateDirectionAndReasonMustBeSubstantive() {
        var plan = validPlan(ArticleFormatProfile.standard());
        ((ObjectNode) plan.path("visual_direction").path("candidates").get(0)).put("direction", "太短");
        ((ObjectNode) plan.path("visual_direction").path("candidates").get(1)).put("reason", "太短");

        var error = rejected(plan);

        assertTrue(error.getMessage().contains("article_visual_direction_invalid"), error.getMessage());
        assertTrue(error.getMessage().contains("article_visual_direction_reason_missing"), error.getMessage());
    }

    @Test
    void conceptBriefExplicitStyleCardMustBeRegistered() {
        var plan = validPlan(ArticleFormatProfile.standard());
        ((ObjectNode) plan.path("image_intents").get(0).path("illustration_brief")).put("style_card", "ghost-style");

        var error = rejected(plan);

        assertTrue(error.getMessage().contains("article_illustration_style_card_unknown"), error.getMessage());
    }

    @Test
    void explicitRegisteredStyleCardIsKeptInsteadOfSelectedDirection() {
        var plan = validPlan(ArticleFormatProfile.standard());
        var brief = (ObjectNode) plan.path("image_intents").get(0).path("illustration_brief");
        brief.put("style_card", "flat-editorial");

        planner().validatePlan(plan, SOURCE, ArticleFormatProfile.standard());
        ArticlePlanner.freezeIllustrationBriefs(plan);

        assertEquals("flat-editorial", brief.path("style_card").asString());
    }

    @Test
    void planInputCarriesStyleCardsAndRecentDirections() {
        var registry = new StyleCardRegistry();
        String raw = ArticlePrompts.planInput("标题", "正文", "", null, null, ArticleFormatProfile.standard(),
            null, registry.all(), Map.of("plain-sketch", 2, "flat-editorial", 1));

        JsonNode input = JSON.readTree(raw);

        assertEquals(registry.ids().size(), input.path("style_cards").size());
        assertTrue(input.path("style_cards").toString().contains("isometric-diagram"));
        assertTrue(input.path("style_cards").toString().contains("style_dna"));
        assertEquals(2, input.path("recent_visual_directions").path("plain-sketch").asInt());
    }

    @Test
    void planInputOmitsRecentDirectionsWhenEmpty() {
        var registry = new StyleCardRegistry();
        JsonNode input = JSON.readTree(ArticlePrompts.planInput("标题", "正文", "", null, null,
            ArticleFormatProfile.standard(), null, registry.all(), Map.of()));

        assertFalse(input.has("recent_visual_directions"));
        assertEquals(registry.ids().size(), input.path("style_cards").size());
    }

    private static HeronBusinessException rejected(ObjectNode plan) {
        return assertThrows(HeronBusinessException.class,
            () -> planner().validatePlan(plan, SOURCE, ArticleFormatProfile.standard()));
    }

    private static ObjectNode validPlan(ArticleFormatProfile format) {
        var plan = JSON.createObjectNode().put("category", "technology").put("viral_potential", 8)
            .put("skeleton", format.skeletons().stream().filter(ArticleAutoContent.SKELETONS::contains)
                .findFirst().orElse("清单指南"))
            .put("reader", "正在用桌面和平板交替处理资料的普通用户")
            .put("promise", "判断自己这一批能不能用上桌面同步")
            .put("angle", "不是所有账号同时开放，先看设置页状态而不是版本号")
            .put("hook_fact", Q1)
            .put("stakes", "判断错了会白等，也可能把正常的分批开放当成故障")
            .put("counter", "看不到入口不等于功能没上线，只说明这一批还没有轮到")
            .put("ending_question", "你手里的设备设置页里出现同步状态了吗？");
        plan.putArray("delta").addObject()
            .put("point", "同题报道没讲分批顺序，先看设置页再决定用不用等")
            .put("card", 1);
        int cards = Math.min(format.maxCards(), Math.max(format.minCards(), (format.minBody() + 299) / 300));
        var outline = plan.putArray("outline");
        var evidence = plan.putArray("evidence_cards");
        for (int i = 1; i <= cards; i++) {
            outline.add("推进点" + i + "：本条补齐一个可核对的信息");
            evidence.addObject()
                .put("claim", "桌面同步从12月8日起向Windows用户分批开放")
                .put("quote", Q1);
        }
        var visual = plan.putObject("visual_direction");
        var candidates = visual.putArray("candidates");
        candidates.addObject().put("style_card", "plain-sketch")
            .put("direction", "白底手绘流程示意，把设置页检查顺序画成一条线")
            .put("reason", "本篇是操作顺序类内容，手绘线稿最能讲清先看哪后看哪");
        candidates.addObject().put("style_card", "flat-editorial")
            .put("direction", "扁平色块并排对比桌面与平板两种入口状态")
            .put("reason", "本篇主题是两种设备的开关差异，扁平色块便于并排对照");
        visual.put("selected", "plain-sketch").put("reason", "先看设置页的顺序是全文主线，线稿流程比色块对比更直接");

        var titles = plan.putArray("title_candidates");
        titles.addObject().put("formula", "数字清单").put("text", "12月8日起桌面同步分批开放，三个地区首批可用").put("evidence_quote", Q1);
        titles.addObject().put("formula", "疑问悬念").put("text", "桌面同步开始开放，为什么平板端还要手动打开").put("evidence_quote", Q2);
        titles.addObject().put("formula", "实用指南").put("text", "先开开关再看联网：桌面同步的检查顺序别弄反").put("evidence_quote", Q1);
        titles.addObject().put("formula", "反转结论").put("text", "不是所有账号都能用：桌面同步的三个状态").put("evidence_quote", Q2);
        titles.addObject().put("formula", "对比站队").put("text", "桌面同步和平板同步，差的不是一个开关").put("evidence_quote", Q1);
        titles.addObject().put("formula", "情绪共鸣").put("text", "等不到桌面同步入口的人，先别急着重装程序").put("evidence_quote", Q2);

        var intents = plan.putArray("image_intents");
        int images = format.minImages();
        for (int i = 0; i < images; i++) {
            var intent = intents.addObject().put("section", (i % cards) + 1).put("role", "scene")
                .put("image_role", i == 0 ? "concept" : "scene").put("query", "desktop app")
                .put("caption_hint", "资料图：桌面程序界面");
            if (i == 0) {
                var brief = intent.putObject("illustration_brief");
                brief.put("anchor", "桌面与平板之间同步文件").put("structure_type", "流程")
                    .put("metaphor", "两台设备经中转箭头连接");
                brief.putArray("elements").add("desktop").add("tablet");
                brief.putArray("labels").add("本机").add("云端");
            }
        }
        plan.putObject("cover_brief")
            .put("promise", "判断自己这一批能不能用上桌面同步，再看要不要等下一批")
            .put("visual", "desktop sync settings")
            .put("avoid", "看不到入口不等于功能没上线，不要暗示全部账号");
        return plan;
    }
}
