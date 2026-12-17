package org.dromara.heron.article.pipeline;

import org.dromara.heron.article.claim.ArticleClaim;
import org.dromara.heron.article.claim.ArticleClaimCompiler;
import org.dromara.heron.article.claim.ArticleClaimGate;
import org.dromara.heron.article.claim.ArticleDocument;
import org.dromara.heron.article.claim.ClaimLedger;
import org.dromara.heron.article.claim.EvidenceSnapshot;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 文体闸命中必须能定位到段并转成单段修复目标，否则修复循环会无目标停止。 */
class ArticleStyleGateRepairRegressionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void claimGateRecordsSlopHitsByParagraphAndKeepsThreshold() {
        var document = document("这不是单年促销，而是连续三年的增长。",
            "这意味着用户会继续购买。", "这意味着价格不是唯一因素。", "普通收尾段落。");
        var ledger = new ClaimLedger(null, List.of(), List.of(), 0, 0, 0, 4);

        var report = new ArticleClaimGate().evaluate(document, snapshot("测试原文。"), ledger, plan());

        assertEquals(3, report.slopHits().size());
        assertEquals(List.of(1, 2, 3), report.slopHits().stream().map(ArticleClaimGate.SlopHit::paragraph).toList());
        assertTrue(report.slopHits().get(0).matched().contains("不是"));
        assertEquals("这意味着", report.slopHits().get(1).matched());
        assertFalse(check(report, "ai_slop").pass());
        assertTrue(check(report, "ai_slop").detail().contains("命中 3 处"));
        assertFalse(report.slopHits().stream().anyMatch(hit -> hit.pattern().isBlank()));

        var withinLimit = new ArticleClaimGate().evaluate(
            document("普通开头。", "这意味着用户会继续购买。", "这意味着价格不是唯一因素。", "普通收尾段落。"),
            snapshot("测试原文。"), ledger, plan());
        assertEquals(2, withinLimit.slopHits().size());
        assertTrue(check(withinLimit, "ai_slop").pass(), "阈值不变：2 处仍通过");
        assertTrue(new ArticleClaimGate.Report(false, List.of(), List.of(), 0, 0, 0, 0).slopHits().isEmpty());
    }

    @Test
    void slopHitsBecomeParagraphRepairTargetsWithCounts() {
        var gate = new ArticleClaimGate.Report(false, List.of("模板腔/空话命中 4 处，上限 2"), List.of(),
            0, 0, 0, 13, List.of(
                new ArticleClaimGate.SlopHit(1, "不是单年促销，而是", "不是[^。！？；\\n]{1,20}而是"),
                new ArticleClaimGate.SlopHit(3, "这意味着", "这意味着"),
                new ArticleClaimGate.SlopHit(3, "这意味着", "这意味着"),
                new ArticleClaimGate.SlopHit(13, "不是长期趋势，而是", "不是[^。！？；\\n]{1,20}而是")));
        var compiled = new ArticleClaimCompiler.Compiled(null, null, null, gate);

        var targets = ArticleRepairer.claimRepairTargets(compiled);

        assertEquals(List.of(1, 3, 13), targets.stream().map(ArticleAutoContent.ReviewTarget::paragraph).toList());
        var third = targets.stream().filter(target -> target.paragraph() == 3).findFirst().orElseThrow();
        assertTrue(third.reason().contains("文体闸命中"));
        assertTrue(third.reason().contains("「这意味着」2 处"), third.reason());
        assertTrue(third.reason().contains("不得新增事实"), third.reason());
    }

    @Test
    void factClaimTargetsKeepPriorityAndCapBeforeSlopHits() {
        var ledger = new ClaimLedger(null, List.of(
            ArticleClaim.unsupported("c1", "p3", "NUMBER", "450 天", "NORMAL", "数字无法定位"),
            ArticleClaim.unsupported("c2", "p5", "QUOTE", "只换电池", "NORMAL", "引语无法定位"),
            ArticleClaim.unsupported("c3", "p2", "BLOCK_COVERAGE", "覆盖不足", "NORMAL", "覆盖"),
            ArticleClaim.supported("c4", "p1", "NUMBER", "12", "NORMAL", List.of())), List.of(), 1, 3, 1, 8);
        var gate = new ArticleClaimGate.Report(false, List.of("证据门禁未过"), List.of(), 1, 3, 1, 8, List.of(
            new ArticleClaimGate.SlopHit(3, "这意味着", "这意味着"),
            new ArticleClaimGate.SlopHit(1, "这意味着", "这意味着"),
            new ArticleClaimGate.SlopHit(13, "这意味着", "这意味着"),
            new ArticleClaimGate.SlopHit(4, "这意味着", "这意味着")));
        var compiled = new ArticleClaimCompiler.Compiled(null, null, ledger, gate);

        var targets = ArticleRepairer.claimRepairTargets(compiled);

        assertEquals(List.of(3, 5, 1, 13), targets.stream().map(ArticleAutoContent.ReviewTarget::paragraph).toList());
        assertTrue(targets.get(0).reason().contains("无据 Claim"));
        assertTrue(targets.get(1).reason().contains("无据 Claim"));
        assertTrue(targets.get(2).reason().contains("文体闸命中"));
        assertTrue(targets.get(3).reason().contains("文体闸命中"));
    }

    private static ArticleClaimGate.Check check(ArticleClaimGate.Report report, String id) {
        return report.checks().stream().filter(item -> id.equals(item.id())).findFirst().orElseThrow();
    }

    private static ArticleDocument document(String... paragraphs) {
        ObjectNode article = JSON.createObjectNode().put("title", "足够长的测试标题用于门禁验证")
            .put("cover_asset_id", "cover-1");
        var parts = article.putArray("paragraphs");
        for (String text : paragraphs) {
            parts.addObject().put("text", text).put("card", 1);
        }
        return ArticleDocument.fromLegacy(article);
    }

    private static EvidenceSnapshot snapshot(String text) {
        return new EvidenceSnapshot("heron-evidence-snapshot/2", "snap-1", "https://example.test/news", "",
            text, List.of(new EvidenceSnapshot.EvidenceSegment("s1", 0, 0, text.length(), text, "")));
    }

    private static ObjectNode plan() {
        return JSON.createObjectNode().put("category", "technology").put("skeleton", "机制解释")
            .put("angle", "解释事实").put("promise", "给出判断依据").put("ending_question", "");
    }
}
