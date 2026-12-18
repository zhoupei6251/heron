package org.dromara.heron.article.quality;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 图文审核终态与结构化问题：四种终态互斥、原因与下一步明确，软门不阻断、事实未复核不能冒充通过。
 */
class ArticleGateVerdictTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static JsonNode report(boolean pass, String... issueJson) {
        String issues = issueJson.length == 0 ? "[]" : "[" + String.join(",", issueJson) + "]";
        return JSON.readTree("{\"scores\":{\"pass\":" + pass + "},\"issues\":" + issues + "}");
    }

    @Test
    @DisplayName("全部通过且无建议 → READY")
    void ready() {
        var verdict = ArticleGateVerdict.evaluate(report(true), true, true, true, 0, 0, true);
        assertEquals(ArticleGateVerdict.State.READY, verdict.state());
        assertTrue(verdict.nextActions().getFirst().contains("发布准入"));
        assertEquals(0, verdict.warningIssues());
    }

    @Test
    @DisplayName("硬门通过但只剩非阻断建议 → READY_WITH_WARNINGS（不算 READY，也不阻断）")
    void readyWithWarnings() {
        var verdict = ArticleGateVerdict.evaluate(report(true,
            "{\"blocksPublish\":false,\"detail\":\"开头可以更抓人\"}"), true, true, true, 0, 0, true);
        assertEquals(ArticleGateVerdict.State.READY_WITH_WARNINGS, verdict.state());
        assertEquals(1, verdict.warningIssues());
        assertEquals(0, verdict.blockingIssues());
        assertTrue(verdict.reason().contains("开头可以更抓人"));
    }

    @Test
    @DisplayName("独立复核不可用或未覆盖全部主张 → NEEDS_REVIEW，不能伪造 READY")
    void incompleteSemanticNeedsReview() {
        var unavailable = ArticleGateVerdict.evaluate(report(true), true, false, false, 0, 0, true);
        assertEquals(ArticleGateVerdict.State.NEEDS_REVIEW, unavailable.state());
        var partial = ArticleGateVerdict.evaluate(report(true), true, true, false, 0, 0, true);
        assertEquals(ArticleGateVerdict.State.NEEDS_REVIEW, partial.state());
        var insufficient = ArticleGateVerdict.evaluate(report(true), true, true, true, 0, 1, true);
        assertEquals(ArticleGateVerdict.State.NEEDS_REVIEW, insufficient.state());
    }

    @Test
    @DisplayName("阻断项 / 事实矛盾 / 作者侧事实闸未过 → BLOCKED，并带修复动作")
    void blocked() {
        var blocked = ArticleGateVerdict.evaluate(report(true,
            "{\"blocksPublish\":true,\"detail\":\"标题含标题党词\"}"), true, true, true, 0, 0, true);
        assertEquals(ArticleGateVerdict.State.BLOCKED, blocked.state());
        assertEquals(1, blocked.blockingIssues());
        assertTrue(blocked.reason().contains("标题党"));

        var contradicted = ArticleGateVerdict.evaluate(report(true), true, true, true, 2, 0, true);
        assertEquals(ArticleGateVerdict.State.BLOCKED, contradicted.state());

        var factGate = ArticleGateVerdict.evaluate(report(true), false, true, true, 0, 0, true);
        assertEquals(ArticleGateVerdict.State.BLOCKED, factGate.state());
    }

    @Test
    @DisplayName("结构化问题按严重度与问题域落盘字段齐全")
    void issueCarriesStructuredFields() {
        var issue = new ArticleQualityGate.Issue("G1", ArticleQualityGate.Severity.BLOCKER,
            ArticleQualityGate.Type.FACT_EVIDENCE, "paragraph:3", "原文没有该数据",
            "按冻结证据修正/删去无据断言", true, true);
        var map = issue.toMap();
        assertEquals("G1", map.get("issueId"));
        assertEquals("BLOCKER", map.get("severity"));
        assertEquals("FACT_EVIDENCE", map.get("type"));
        assertEquals("paragraph:3", map.get("location"));
        assertEquals(Boolean.TRUE, map.get("needsResearch"));
        assertEquals(Boolean.TRUE, map.get("blocksPublish"));

        var report = new ArticleQualityGate.Report(40, 40, 40, "C", false, java.util.List.of(),
            java.util.List.of(), java.util.List.of(), java.util.List.of(), java.util.Map.of(), "s",
            java.util.List.of(issue, new ArticleQualityGate.Issue("G2", ArticleQualityGate.Severity.MINOR,
                ArticleQualityGate.Type.EDITORIAL, "paragraph:2", "表达生硬", "局部润色", false, false)));
        assertEquals(1, report.blockingIssues().size());
        assertEquals(1, report.warningIssues().size());
    }

    @Test
    @DisplayName("质量分低于自动发布线但无硬阻断 → NEEDS_REVIEW，可冻结预览稿但不得自动发布")
    void belowThresholdWithoutHardBlockNeedsReview() {
        var verdict = ArticleGateVerdict.evaluate(report(false,
            "{\"blocksPublish\":false,\"severity\":\"MAJOR\",\"detail\":\"第 3 段复述第 2 段\"}"), true, true, true, 0, 0, true);
        assertEquals(ArticleGateVerdict.State.NEEDS_REVIEW, verdict.state());
        assertTrue(verdict.reason().contains("不得自动发布"));
        assertTrue(verdict.nextActions().stream().anyMatch(action -> action.contains("有限局部修订")));
        assertEquals(0, verdict.blockingIssues());
    }

    @Test
    @DisplayName("独立编辑复核要求修改 → NEEDS_REVIEW")
    void editorialChangesRequested() {
        var verdict = ArticleGateVerdict.evaluate(report(true), true, true, true, 0, 0, false);
        assertEquals(ArticleGateVerdict.State.NEEDS_REVIEW, verdict.state());
        assertTrue(verdict.reason().contains("编辑"));
    }
}
