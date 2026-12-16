package org.dromara.heron.article.pipeline;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.dromara.heron.article.pipeline.ArticleFactRepairLoop.State;
import org.dromara.heron.article.pipeline.ArticleFactRepairLoop.Terminal;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import static org.dromara.heron.article.pipeline.ArticleModelCall.JSON;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 事实修复闭环：用 Run 2132764811564560384（蚊子抗药性）的真实失败形态做夹具。
 *
 * <p>第 2 段对应原稿第 12 段的无依据比较，第 3 段对应第 14 段把原文明确的「其余四种酶同样明显参与」写成无法判断。</p>
 */
@DisplayName("事实修复闭环：规划、证据修订、程序校验与终态")
class ArticleFactRepairLoopTest {

    private static final String PLAN_SYSTEM = "PLAN-SYSTEM";
    private static final String REPAIR_SYSTEM = "REPAIR-SYSTEM";
    private static final String CARD_QUOTE = "这种酶专门分解高效氯氰菊酯等杀虫剂中常见的某些化合物，接触杀虫剂后，β-酯酶的活性升至原来的 21 倍以上。";
    private static final String SIMULATION = "计算机模拟也显示，其与杀虫剂具有较强的结合能力，表明 β-酯酶是蚊子抵御化学杀伤的主要防御力量。";
    private static final String OTHERS = "其余四种酶同样明显参与了解毒过程。";
    private static final String SOURCE = CARD_QUOTE + SIMULATION + "库马尔指出，其他酶虽然也能广泛应对多种毒素，但对这种特定杀虫剂未必有同样的针对性。"
        + OTHERS + "细胞色素 P450 酶（CYP450）有助于处理多种外源化学物质，谷胱甘肽 S-转移酶（GST）则通过将保护性分子连接到有毒化合物上发挥作用。";
    private static final String P1 = "研究团队让活蚊接触高效氯氰菊酯，再测量几种解毒酶的水平变化，想看清是哪种酶在帮蚊子扛住药剂。";
    private static final String P2 = "在参与解毒的酶里，β-酯酶的反应最突出。它专门分解高效氯氰菊酯等杀虫剂中常见的某些化合物，针对性比其他酶更强。";
    private static final String P3 = "接触杀虫剂后，β-酯酶的活性升至原来的 21 倍以上。至于其他酶是否参与、强弱如何，现有材料无法判断。";
    private static final String P4 = "计算机模拟也显示，β-酯酶与杀虫剂具有较强的结合能力，研究者据此认为它是蚊子抵御化学杀伤的主要防御力量。";
    private static final String P2_FIXED = "在参与解毒的酶里，β-酯酶专门分解高效氯氰菊酯等杀虫剂中常见的某些化合物。";
    private static final String P3_FIXED = "接触杀虫剂后，β-酯酶的活性升至原来的 21 倍以上。其余四种酶同样明显参与了解毒过程。";

    private final OpenAiModelClient llm = mock(OpenAiModelClient.class);
    private final ArticleFactRepairLoop loop = new ArticleFactRepairLoop(new ArticleModelCall(llm), PLAN_SYSTEM, REPAIR_SYSTEM);

    @Test
    @DisplayName("无依据比较：L1 删掉比较，保留有据机制，交回复审")
    void repairsUnsupportedComparison() {
        answerPlan(plan(item("F1", 2, "L1")));
        answerRepair(repair(patch(2, P2_FIXED, CARD_QUOTE.substring(0, 25))));

        ObjectNode candidate = loop.repair(review(comparison()), draft(), planned(), List.of(SOURCE), null);

        assertEquals(P2_FIXED, text(candidate, 2));
        assertEquals(P3, text(candidate, 3));
        assertEquals(State.REAUDIT_RUNNING, loop.state());
        JsonNode round = loop.trace().path("rounds").get(0);
        assertEquals("ACCEPTED", round.path("result").asString());
        assertEquals("L1", round.path("strategy").path("F1").asString());
        assertEquals(P2, round.path("before").get(1).asString());
        assertEquals(P2_FIXED, round.path("after").get(1).asString());
        assertEquals(2, round.path("model_call_count").asInt());
        // 规划必须看到问题本身、定位到的原文和本段证据卡，不能只拿到正文。
        verify(llm).chatWithoutUsage(contains(PLAN_SYSTEM), org.mockito.ArgumentMatchers.argThat(payload -> {
            JsonNode issue = JSON.readTree(payload).path("issues").path(0);
            return "F1".equals(issue.path("issue_id").asString()) && issue.path("evidence_card").isObject()
                && !issue.path("located_evidence").asString("").isBlank()
                && "L1".equals(issue.path("minimum_strategy").asString());
        }), anyString(), nullable(Duration.class));
    }

    @Test
    @DisplayName("明确事实被写成无法判断：按定位原文恢复，并把原文补登为本段证据")
    void restoresFactWeakenedIntoUncertainty() {
        answerPlan(plan(item("F2", 3, "L1")));
        answerRepair(repair(patch(3, P3_FIXED, OTHERS)));

        ObjectNode candidate = loop.repair(review(falseUncertainty()), draft(), planned(), List.of(SOURCE), null);

        assertEquals(P3_FIXED, text(candidate, 3));
        assertEquals(OTHERS, candidate.path("paragraphs").get(2).path("evidence_quotes").get(0).asString());
        verify(llm).chatWithoutUsage(contains(REPAIR_SYSTEM), contains("supplementary_evidence"), anyString(), nullable(Duration.class));
        // 补登后的段落仍要过成稿证据闸：引文能在原文定位，强度与数字按卡加补登引文判断。
        assertTrue(ArticleDrafter.paragraphTextIssues(3, P3_FIXED,
            ArticleDrafter.supplementedCard(card(), candidate.path("paragraphs").get(2), SOURCE, 3), SOURCE).isEmpty());
    }

    @Test
    @DisplayName("仍把明确事实写成不确定：程序校验拒绝")
    void keepsRejectingFalseUncertainty() {
        answerPlan(plan(item("F2", 3, "L3")));
        answerRepair(repair(patch(3, "接触杀虫剂后，β-酯酶的活性升至原来的 21 倍以上。其他酶是否参与仍难以判断。", OTHERS)));

        var failure = assertThrows(Terminal.class,
            () -> loop.repair(review(falseUncertainty()), draft(), planned(), List.of(SOURCE), null));

        assertEquals(State.REPAIR_EXHAUSTED, loop.state());
        assertTrue(loop.trace().path("rounds").get(0).path("validation").toString().contains("FALSE_UNCERTAINTY"));
        assertEquals("article_auto_review_rejected", failure.getCode());
    }

    @Test
    @DisplayName("修订结果与原文一致：判 NO_EFFECTIVE_CHANGE 立即终止，不再调用模型")
    void stopsImmediatelyWhenNothingChanged() {
        answerPlan(plan(item("F1", 2, "L1")));
        answerRepair(repair(patch(2, P2, CARD_QUOTE.substring(0, 25))));

        var failure = assertThrows(Terminal.class,
            () -> loop.repair(review(comparison()), draft(), planned(), List.of(SOURCE), null));

        assertTrue(failure.getMessage().contains("NO_EFFECTIVE_CHANGE"));
        assertEquals(State.QUALITY_REJECTED, loop.state());
        verify(llm, times(2)).chatWithoutUsage(anyString(), anyString(), anyString(), nullable(Duration.class));
    }

    @Test
    @DisplayName("模型自报 no_effective_change：同样终止")
    void stopsWhenModelReportsNoEffectiveChange() {
        answerPlan(plan(item("F1", 2, "L1")));
        answerRepair(repair().put("no_effective_change", true).put("changes_summary", "证据不允许改动"));

        var failure = assertThrows(Terminal.class,
            () -> loop.repair(review(comparison()), draft(), planned(), List.of(SOURCE), null));
        assertTrue(failure.getMessage().contains("NO_EFFECTIVE_CHANGE"));
        verify(llm, times(2)).chatWithoutUsage(anyString(), anyString(), anyString(), nullable(Duration.class));
    }

    @Test
    @DisplayName("修订新增证据外事实：拒绝候选，按 L1→L2→L3 升级，3 轮用满即终止")
    void rejectsInventedFactsAndExhaustsAfterThreeRounds() {
        String invented = "在参与解毒的酶里，β-酯酶专门分解高效氯氰菊酯等杀虫剂中常见的某些化合物，CYP450 的作用只有它的 35 分之一。";
        answerPlan(plan(item("F1", 2, "L1")));
        answerRepair(repair(patch(2, invented, CARD_QUOTE.substring(0, 25))));

        var failure = assertThrows(Terminal.class,
            () -> loop.repair(review(comparison()), draft(), planned(), List.of(SOURCE), null));

        assertEquals(State.REPAIR_EXHAUSTED, loop.state());
        assertTrue(failure.getMessage().contains("L3"));
        ArrayNode rounds = (ArrayNode) loop.trace().path("rounds");
        assertEquals(ArticleFactRepairLoop.MAX_ROUNDS, rounds.size());
        assertEquals(List.of("L1", "L2", "L3"), List.of(rounds.get(0).path("strategy").path("F1").asString(),
            rounds.get(1).path("strategy").path("F1").asString(), rounds.get(2).path("strategy").path("F1").asString()));
        String violations = rounds.get(0).path("validation").path("violations").toString();
        assertTrue(violations.contains("UNMAPPED_FACT") && violations.contains("CYP450"), violations);
        assertTrue(violations.contains("35"), violations);
        assertEquals("REJECTED", rounds.get(0).path("result").asString());
        verify(llm, times(6)).chatWithoutUsage(anyString(), anyString(), anyString(), nullable(Duration.class));
    }

    @Test
    @DisplayName("L1 未过校验：下一轮规划拿到最低 L2，L2 修好即交回复审")
    void escalatesFromL1ToL2() {
        String keepsComparison = "在参与解毒的酶里，β-酯酶的反应更突出，它专门分解高效氯氰菊酯等杀虫剂中常见的某些化合物。";
        answerPlan(plan(item("F1", 2, "L1")));
        when(llm.chatWithoutUsage(contains(REPAIR_SYSTEM), anyString(), anyString(), nullable(Duration.class)))
            .thenReturn(repair(patch(2, keepsComparison, CARD_QUOTE.substring(0, 25))).toString(),
                repair(patch(2, P2_FIXED, CARD_QUOTE.substring(0, 25))).toString());

        ObjectNode candidate = loop.repair(review(comparison()), draft(), planned(), List.of(SOURCE), null);

        assertEquals(P2_FIXED, text(candidate, 2));
        JsonNode rounds = loop.trace().path("rounds");
        assertTrue(rounds.get(0).path("validation").toString().contains("UNSUPPORTED_COMPARISON"));
        assertEquals("L2", rounds.get(1).path("strategy").path("F1").asString());
        verify(llm).chatWithoutUsage(contains(PLAN_SYSTEM), contains("\"minimum_strategy\":\"L2\""), anyString(), nullable(Duration.class));
    }

    @Test
    @DisplayName("多段问题：一次修订分别改两段，未授权段落不动")
    void repairsSeveralParagraphsSeparately() {
        answerPlan(plan(item("F1", 2, "L1"), item("F2", 3, "L1")));
        var output = repair(patch(2, P2_FIXED, CARD_QUOTE.substring(0, 25)));
        appendPatch(output, 3, P3_FIXED, OTHERS);
        answerRepair(output);

        var findings = JSON.createArrayNode().add(comparison()).add(falseUncertainty());
        ObjectNode candidate = loop.repair(review(findings), draft(), planned(), List.of(SOURCE), null);

        assertEquals(P1, text(candidate, 1));
        assertEquals(P2_FIXED, text(candidate, 2));
        assertEquals(P3_FIXED, text(candidate, 3));
        assertEquals(P4, text(candidate, 4));
        assertEquals("[2,3]", loop.trace().path("rounds").get(0).path("changed_paragraph_ids").toString());
    }

    @Test
    @DisplayName("改了授权外的段落：拒绝候选")
    void rejectsPatchesOutsideTheAuthorizedParagraphs() {
        answerPlan(plan(item("F1", 2, "L1")));
        var output = repair(patch(2, P2_FIXED, CARD_QUOTE.substring(0, 25)));
        appendPatch(output, 4, P4.replace("研究者据此认为", "研究者判断"), SIMULATION.substring(0, 20));
        when(llm.chatWithoutUsage(contains(REPAIR_SYSTEM), anyString(), anyString(), nullable(Duration.class)))
            .thenReturn(output.toString(), repair(patch(2, P2_FIXED, CARD_QUOTE.substring(0, 25))).toString());

        ObjectNode candidate = loop.repair(review(comparison()), draft(), planned(), List.of(SOURCE), null);

        assertTrue(loop.trace().path("rounds").get(0).path("validation").toString().contains("UNAUTHORIZED_PARAGRAPH"));
        assertEquals(P4, text(candidate, 4));
    }

    @Test
    @DisplayName("复审后同一段仍判负：升级粒度；L3 之后仍判负即终止")
    void escalatesRecurringIssuesAcrossReauditsAndStopsAfterL3() {
        var calls = new AtomicInteger();
        answerPlan(plan(item("F1", 2, "L1")));
        when(llm.chatWithoutUsage(contains(REPAIR_SYSTEM), anyString(), anyString(), nullable(Duration.class)))
            .thenAnswer(call -> repair(patch(2, calls.incrementAndGet() % 2 == 1 ? P2_FIXED
                : "在参与解毒的酶里，β-酯酶专门分解高效氯氰菊酯等杀虫剂中常见的化合物。", CARD_QUOTE.substring(0, 25))).toString());
        JsonNode draft = draft();

        draft = loop.repair(review(comparison()), draft, planned(), List.of(SOURCE), null);
        draft = loop.repair(review(comparison()), draft, planned(), List.of(SOURCE), null);
        draft = loop.repair(review(comparison()), draft, planned(), List.of(SOURCE), null);
        JsonNode last = draft;

        JsonNode rounds = loop.trace().path("rounds");
        assertEquals("L2", rounds.get(1).path("strategy").path("F1").asString());
        assertEquals("L3", rounds.get(2).path("strategy").path("F1").asString());
        var failure = assertThrows(Terminal.class,
            () -> loop.repair(review(comparison()), last, planned(), List.of(SOURCE), null));
        assertEquals(State.REPAIR_EXHAUSTED, loop.state());
        assertTrue(failure.getMessage().contains("L3"));
    }

    @Test
    @DisplayName("审核自报证据不足：不调用修复模型，直接终止并要求补充研究")
    void stopsWithoutModelCallsWhenTheAuditCannotCiteEvidence() {
        ObjectNode finding = falseUncertainty();
        finding.put("evidence_insufficient", true).put("evidence_quote", "");

        var failure = assertThrows(Terminal.class,
            () -> loop.repair(review(finding), draft(), planned(), List.of(SOURCE), null));

        assertTrue(failure.getMessage().contains("补充研究"));
        assertEquals(State.QUALITY_REJECTED, loop.state());
        verify(llm, never()).chatWithoutUsage(anyString(), anyString(), anyString(), nullable(Duration.class));
    }

    @Test
    @DisplayName("要按原文恢复但引文在原文里找不到：不凭空生成结论")
    void refusesToRestoreFromAnUnlocatableQuote() {
        ObjectNode finding = falseUncertainty();
        finding.put("evidence_quote", "其余四种酶都被证明比β-酯酶更重要。");

        var failure = assertThrows(Terminal.class,
            () -> loop.repair(review(finding), draft(), planned(), List.of(SOURCE), null));

        assertTrue(failure.getMessage().contains("逐字定位"));
        verify(llm, never()).chatWithoutUsage(anyString(), anyString(), anyString(), nullable(Duration.class));
    }

    @Test
    @DisplayName("规划判定需要补充研究：终止，不进入修订")
    void stopsWhenThePlannerAsksForResearch() {
        var plan = plan(item("F1", 2, "L1"));
        plan.putArray("needs_research").addObject().put("issue_id", "F1").put("reason", "原文没有比较依据");
        answerPlan(plan);

        var failure = assertThrows(Terminal.class,
            () -> loop.repair(review(comparison()), draft(), planned(), List.of(SOURCE), null));

        assertTrue(failure.getMessage().contains("补充研究"));
        verify(llm, never()).chatWithoutUsage(contains(REPAIR_SYSTEM), anyString(), anyString(), nullable(Duration.class));
    }

    @Test
    @DisplayName("终态记录带每轮版本、计划、模型输出与耗时")
    void terminalCarriesTheFullRoundTrace() {
        answerPlan(plan(item("F1", 2, "L1")));
        answerRepair(repair(patch(2, P2, CARD_QUOTE.substring(0, 25))));

        var failure = assertThrows(Terminal.class,
            () -> loop.repair(review(comparison()), draft(), planned(), List.of(SOURCE), null));

        JsonNode trace = failure.trace();
        assertEquals(ArticleFactRepairLoop.TRACE_SCHEMA, trace.path("schema").asString());
        assertEquals("QUALITY_REJECTED", trace.path("state").asString());
        JsonNode round = trace.path("rounds").get(0);
        for (String field : List.of("before", "before_sha256", "audit_findings", "plan_output", "plan",
            "repair_output", "strategy", "elapsed_ms", "model_calls", "states")) {
            assertFalse(round.path(field).isMissingNode(), field);
        }
        assertEquals("[\"REPAIR_PLANNING\",\"REPAIR_RUNNING\",\"REPAIR_VALIDATING\"]", round.path("states").toString());
    }

    // ---- 夹具 ----

    private void answerPlan(ObjectNode plan) {
        when(llm.chatWithoutUsage(contains(PLAN_SYSTEM), anyString(), anyString(), nullable(Duration.class)))
            .thenReturn(plan.toString());
    }

    private void answerRepair(ObjectNode repair) {
        when(llm.chatWithoutUsage(contains(REPAIR_SYSTEM), anyString(), anyString(), nullable(Duration.class)))
            .thenReturn(repair.toString());
    }

    private static ObjectNode plan(ObjectNode... items) {
        var plan = JSON.createObjectNode();
        var array = plan.putArray("items");
        for (ObjectNode item : items) array.add(item);
        plan.putArray("needs_research");
        return plan;
    }

    private static ObjectNode item(String issue, int paragraph, String strategy) {
        var item = JSON.createObjectNode().put("issue_id", issue).put("paragraph_id", paragraph)
            .put("strategy", strategy).put("diagnosis", "按原文口径修").put("action", "DELETE_UNSUPPORTED");
        item.putArray("evidence_quotes");
        return item;
    }

    private static ObjectNode repair() {
        var output = JSON.createObjectNode().put("repair_strategy", "L1").put("changes_summary", "按证据修订")
            .put("no_effective_change", false);
        output.putArray("changed_paragraph_ids");
        output.putArray("paragraph_patches");
        output.putArray("source_evidence_mapping");
        output.putArray("unresolved_issues");
        return output;
    }

    private static ObjectNode repair(ObjectNode patch) {
        var output = repair();
        appendPatch(output, patch.path("paragraph_id").asInt(), patch.path("text").asString(), patch.path("quote").asString());
        return output;
    }

    private static ObjectNode patch(int paragraph, String text, String quote) {
        return JSON.createObjectNode().put("paragraph_id", paragraph).put("text", text).put("quote", quote);
    }

    private static void appendPatch(ObjectNode output, int paragraph, String text, String quote) {
        ((ArrayNode) output.path("changed_paragraph_ids")).add(paragraph);
        ((ArrayNode) output.path("paragraph_patches")).addObject().put("paragraph_id", paragraph).put("text", text);
        ((ArrayNode) output.path("source_evidence_mapping")).addObject().put("paragraph_id", paragraph)
            .put("claim", text).put("evidence_quote", quote);
    }

    private static ObjectNode comparison() {
        return JSON.createObjectNode().put("issue_id", "F1").put("paragraph", 2)
            .put("violation_type", "UNSUPPORTED_COMPARISON").put("severity", "BLOCKER")
            .put("draft", "在参与解毒的酶里，β-酯酶的反应最突出。")
            .put("source", "这种酶专门分解高效氯氰菊酯等杀虫剂中常见的某些化合物")
            .put("violation_reason", "卡 1 没有与其他酶的比较")
            .put("required_action", "删掉比较").put("suggested_repair_strategy", "L1")
            .put("fix", "β-酯酶专门分解高效氯氰菊酯等杀虫剂中常见的某些化合物。");
    }

    private static ObjectNode falseUncertainty() {
        return JSON.createObjectNode().put("issue_id", "F2").put("paragraph_id", 3)
            .put("violation_type", "FALSE_UNCERTAINTY").put("severity", "BLOCKER")
            .put("actual_claim", "至于其他酶是否参与、强弱如何，现有材料无法判断。")
            .put("evidence_quote", OTHERS)
            .put("violation_reason", "原文明确写其余四种酶同样明显参与解毒")
            .put("required_action", "按原文恢复").put("repair_constraints", "保留 21 倍")
            .put("suggested_repair_strategy", "L1");
    }

    private static ObjectNode review(JsonNode findings) {
        var review = JSON.createObjectNode().put("pass", false).put("part", "paragraph").put("reason", "事实未过");
        if (findings.isArray()) review.set("fact_findings", findings);
        else review.putArray("fact_findings").add(findings);
        return review;
    }

    private static ObjectNode card() {
        return JSON.createObjectNode().put("claim", "β-酯酶专门分解某些化合物，接触后活性升至原来的21倍以上")
            .put("quote", CARD_QUOTE);
    }

    private static ObjectNode briefPlan() {
        var plan = JSON.createObjectNode().put("promise", "讲清蚊子靠哪种酶扛住杀虫剂")
            .put("ending_question", "你家附近的蚊子还怕杀虫剂吗？");
        var cards = plan.putArray("evidence_cards");
        cards.add(card());
        cards.addObject().put("claim", "模拟显示β-酯酶与杀虫剂强结合，可能是主要防御力量").put("quote", SIMULATION);
        return plan;
    }

    private static ArticleAutoContent.PlanStage planned() {
        return new ArticleAutoContent.PlanStage(briefPlan(), null, "", SOURCE, SOURCE, ArticleFormatProfile.standard());
    }

    private static ObjectNode draft() {
        var draft = JSON.createObjectNode().put("title", "蚊子扛住杀虫剂，靠的是哪一种解毒酶在加班");
        var paragraphs = draft.putArray("paragraphs");
        paragraphs.addObject().put("card", 1).put("text", P1);
        paragraphs.addObject().put("card", 1).put("text", P2);
        paragraphs.addObject().put("card", 1).put("text", P3);
        paragraphs.addObject().put("card", 2).put("text", P4);
        return draft;
    }

    private static String text(JsonNode draft, int paragraph) {
        return draft.path("paragraphs").get(paragraph - 1).path("text").asString();
    }
}
