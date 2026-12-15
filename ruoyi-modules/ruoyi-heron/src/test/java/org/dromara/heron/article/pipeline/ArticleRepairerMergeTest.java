package org.dromara.heron.article.pipeline;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.*;

/** 审稿要求「删并段」时能被解析并执行：保留段吞掉复述句，其余段删掉，卡绑定不漂移。 */
class ArticleRepairerMergeTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 常见写法都要认：半角、全角波浪、破折号范围段，以及点名保留段。 */
    @Test
    void parsesMergeRangeFromReviewProse() {
        var target = ArticleRepairer.mergeTarget("第4-6段：同一“300多个站”事实连写三段，保留第4段，删并复述。");
        assertNotNull(target);
        assertEquals(4, target.from());
        assertEquals(6, target.to());
        assertEquals(4, target.keep());

        var fullWidth = ArticleRepairer.mergeTarget("第 13～15 段：同卡5连写“无即时代价”，删去重复和推论。");
        assertNotNull(fullWidth);
        assertEquals(13, fullWidth.from());
        assertEquals(15, fullWidth.to());
        // 没点名保留段时按区间首段。
        assertEquals(0, fullWidth.keep());
    }

    /** 单段命中、缺区间、区间倒置都不删并，交给单段修订。 */
    @Test
    void ignoresProseThatIsNotAMergeRange() {
        assertNull(ArticleRepairer.mergeTarget("第 3 段：末句原文没有，改为已证事实。"));
        assertNull(ArticleRepairer.mergeTarget("第 6-4 段：写反了"));
        assertNull(ArticleRepairer.mergeTarget(""));
    }

    /** 点名区间外的保留段不可信，退回区间首段，避免把别处的事实并进来。 */
    @Test
    void keepOutsideRangeFallsBackToFirstParagraph() {
        var target = ArticleRepairer.mergeTarget("第 16-18 段：保留第 2 段，删并复述。");
        assertNotNull(target);
        assertEquals(0, target.keep());
    }

    /** 合并只追加保留段还没说过的句子，再删掉其余段；card 沿用保留段。 */
    @Test
    void mergeKeepsRetainedParagraphAndDropsRepeatedSentences() {
        var draft = JSON.createObjectNode();
        var paragraphs = draft.putArray("paragraphs");
        paragraphs.addObject().put("card", 2).put("text", "这套系统已推广到 300 多个站。");
        paragraphs.addObject().put("card", 2).put("text", "换句话说，这不是单点试用。");
        paragraphs.addObject().put("card", 2).put("text", "覆盖扩大后，单个站点的占位问题会被放大。");
        paragraphs.addObject().put("card", 3).put("text", "按设计，轮到后系统指定车位。");

        var merged = ArticleRepairer.mergeParagraphs(draft,
            new ArticleRepairer.MergeTarget(1, 3, 1, "保留第 1 段"));

        var result = merged.path("paragraphs");
        assertEquals(2, result.size());
        assertEquals(2, result.get(0).path("card").asInt());
        assertEquals("这套系统已推广到 300 多个站。换句话说，这不是单点试用。覆盖扩大后，单个站点的占位问题会被放大。",
            result.get(0).path("text").asString());
        assertEquals(3, result.get(1).path("card").asInt());
    }

    /** 保留段里已有的句子不重复追加；区间不足两段直接拒绝，不静默当成功。 */
    @Test
    void mergeDoesNotRepeatSentencesAlreadyInRetainedParagraph() {
        var draft = JSON.createObjectNode();
        var paragraphs = draft.putArray("paragraphs");
        paragraphs.addObject().put("card", 1).put("text", "系统给出车位号不等于有空位。");
        paragraphs.addObject().put("card", 1).put("text", "系统给出车位号不等于有空位。守规矩的人也白等。");

        var merged = ArticleRepairer.mergeParagraphs(draft, new ArticleRepairer.MergeTarget(1, 2, 1, "保留第 1 段"));

        assertEquals(1, merged.path("paragraphs").size());
        assertEquals("系统给出车位号不等于有空位。守规矩的人也白等。", merged.path("paragraphs").get(0).path("text").asString());
        assertThrows(org.dromara.heron.domain.HeronBusinessException.class,
            () -> ArticleRepairer.mergeParagraphs(draft, new ArticleRepairer.MergeTarget(1, 1, 1, "单段不算删并")));
    }

    /** 跨证据卡的删并会直接拒绝，不能把别的卡上的事实并进来。 */
    @Test
    void mergeRejectsCrossCardRanges() {
        var draft = JSON.createObjectNode();
        var paragraphs = draft.putArray("paragraphs");
        paragraphs.addObject().put("card", 1).put("text", "第一段。");
        paragraphs.addObject().put("card", 2).put("text", "第二段。");
        assertThrows(org.dromara.heron.domain.HeronBusinessException.class,
            () -> ArticleRepairer.mergeParagraphs(draft, new ArticleRepairer.MergeTarget(1, 2, 1, "保留第 1 段")));
    }

    /** 事实阻断仍走单段修订：审稿同时报事实问题时不在这一轮删段。 */
    @Test
    void factFindingsBlockMergeInTheSameRound() {
        ObjectNode review = JSON.createObjectNode();
        review.putArray("fact_findings").addObject().put("paragraph", 3);
        review.putObject("quality").putArray("must_fix").add("第 4-6 段：保留第 4 段，删并复述。");

        assertNull(ArticleRepairer.mergeTarget(review));
    }
}
