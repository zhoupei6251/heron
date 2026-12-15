package org.dromara.heron.article.quality;

import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 格式档案只改叙事与结构区间；默认档案必须与历史契约一致。 */
class ArticleFormatProfileTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void defaultProfileKeepsHistoricalContract() {
        ArticleFormatProfile standard = ArticleFormatProfile.standard();
        assertThat(standard.id()).isEqualTo("standard");
        assertThat(standard.minCards()).isEqualTo(6);
        assertThat(standard.maxCards()).isEqualTo(10);
        assertThat(standard.minParagraphs()).isEqualTo(18);
        assertThat(standard.maxParagraphs()).isEqualTo(30);
        // P2 起篇幅按格式拉开：标准 1800-3000，快讯 600-1200。
        assertThat(standard.minBody()).isEqualTo(1800);
        assertThat(standard.maxBody()).isEqualTo(3000);
        assertThat(ArticleFormatProfile.resolve(null)).isSameAs(standard);
        assertThat(ArticleFormatProfile.resolve("  ")).isSameAs(standard);
    }

    /** 篇幅按格式拉开：快讯不该被要求写到两千字，数据故事不该被逼到三千字。 */
    @Test
    void bodyRangeDiffersByFormat() {
        assertThat(ArticleFormatProfile.resolve("breaking-news").maxBody()).isLessThanOrEqualTo(1200);
        assertThat(ArticleFormatProfile.resolve("data-story").maxBody()).isLessThanOrEqualTo(2200);
        assertThat(ArticleFormatProfile.resolve("deep-explainer").minBody()).isGreaterThanOrEqualTo(1800);
    }

    /** 策划目标收窄浮动带：目标 1500 时区间是 1200-1800，且不越出格式两端。 */
    @Test
    void limitsFollowThePlannedBodyTarget() {
        ArticleFormatProfile standard = ArticleFormatProfile.standard();
        var narrowed = standard.limitsFor(1500);
        assertThat(narrowed.minBody()).isEqualTo(1800);
        assertThat(narrowed.maxBody()).isEqualTo(1800);
        var wide = ArticleFormatProfile.resolve("breaking-news").limitsFor(1000);
        assertThat(wide.minBody()).isEqualTo(800);
        assertThat(wide.maxBody()).isEqualTo(1200);
        assertThat(standard.limitsFor(0)).isEqualTo(standard.limits());
    }

    /** 配图数量与数字达标线随格式冻结：默认档案保持 4-8 张、2 个数字，知识/解释类不逼数字、可只配 3 张。 */
    @Test
    void imageRangeAndNumberFloorFollowFormat() {
        ArticleFormatProfile standard = ArticleFormatProfile.standard();
        assertThat(standard.minImages()).isEqualTo(4);
        assertThat(standard.maxImages()).isEqualTo(8);
        assertThat(standard.gate().minNumbers()).isEqualTo(2);
        assertThat(standard.limits().minImages()).isEqualTo(4);
        assertThat(standard.limitsFor(2000, 7).maxImages()).isEqualTo(8);
        ArticleFormatProfile knowledge = ArticleFormatProfile.resolve("knowledge");
        assertThat(knowledge.minImages()).isEqualTo(3);
        assertThat(knowledge.gate().minNumbers()).isZero();
        assertThat(ArticleFormatProfile.resolve("deep-explainer").gate().minNumbers()).isZero();
        assertThat(ArticleFormatProfile.resolve("data-story").gate().minNumbers()).isGreaterThanOrEqualTo(3);
        assertThat(knowledge.contentHash()).isNotEqualTo(standard.contentHash());
    }

    @Test
    void unknownProfileIsRejectedInsteadOfSilentlyFallingBack() {
        assertThatThrownBy(() -> ArticleFormatProfile.resolve("no-such-format"))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("未知文章格式");
    }

    @Test
    void profilesHaveStableButDistinctHashes() {
        ArticleFormatProfile breaking = ArticleFormatProfile.resolve("breaking-news");
        assertThat(breaking.contentHash()).isEqualTo(ArticleFormatProfile.resolve("breaking-news").contentHash());
        assertThat(breaking.contentHash()).hasSize(64).isNotEqualTo(ArticleFormatProfile.standard().contentHash());
        assertThat(breaking.skeletons()).doesNotContain("清单指南");
    }

    @Test
    void qualityGateAcceptsBreakingNewsShapeThatDefaultRejects() {
        // 17 段、每段 140 字：落在 breaking-news（16-24 段）内，但不够 standard 的 18 段下限。
        JsonNode article = article(17, 140);
        JsonNode review = review(17);

        ArticleQualityGate.Report standard = new ArticleQualityGate().evaluate(article, JSON.createObjectNode(),
            "来源正文", review, "标题", ArticleFormatProfile.standard().limits());
        ArticleQualityGate.Report breaking = new ArticleQualityGate().evaluate(article, JSON.createObjectNode(),
            "来源正文", review, "标题", ArticleFormatProfile.resolve("breaking-news").limits());

        assertThat(standard.hardViolations()).anyMatch(v -> v.contains("正文段数"));
        assertThat(breaking.hardViolations()).noneMatch(v -> v.contains("正文段数"));
    }

    @Test
    void standardGatePolicyKeepsHistoricalValues() {
        ArticleFormatProfile.GatePolicy policy = ArticleFormatProfile.standard().gate();
        assertThat(policy).isEqualTo(ArticleFormatProfile.GatePolicy.standard());
        assertThat(policy.threshold()).isEqualTo(78);
        assertThat(policy.maxAiSmell()).isEqualTo(3);
        assertThat(policy.earlyStake()).isEqualTo(6);
    }

    @Test
    void knowledgeProfileDropsPersonStyleRequirements() {
        ArticleFormatProfile knowledge = ArticleFormatProfile.resolve("knowledge");
        assertThat(knowledge.gate().earlyStake()).isZero();
        assertThat(knowledge.gate().emotional()).isLessThan(
            ArticleFormatProfile.standard().gate().emotional());
    }

    @Test
    void gatePolicyChangesEditorialScoreForSameReview() {
        JsonNode article = article(18, 140);
        JsonNode review = review(18);
        ((tools.jackson.databind.node.ObjectNode) review.path("quality")).put("emotional_pull", 5);
        ((tools.jackson.databind.node.ObjectNode) review.path("quality")).put("insight", 9);

        ArticleFormatProfile standard = ArticleFormatProfile.standard();
        ArticleFormatProfile knowledge = ArticleFormatProfile.resolve("knowledge");
        ArticleQualityGate.Report standardReport = new ArticleQualityGate().evaluate(article,
            JSON.createObjectNode(), "来源正文", review, "标题", standard.limits(), standard.gate());
        ArticleQualityGate.Report knowledgeReport = new ArticleQualityGate().evaluate(article,
            JSON.createObjectNode(), "来源正文", review, "标题", knowledge.limits(), knowledge.gate());

        assertThat(knowledgeReport.editorialScore()).isNotEqualTo(standardReport.editorialScore());
    }

    private static JsonNode article(int paragraphs, int paragraphChars) {
        ObjectNode article = JSON.createObjectNode();
        article.put("title", "12月8日起桌面同步开放，首批用户怎么判断");
        ArrayNode body = article.putArray("paragraphs");
        for (int i = 0; i < paragraphs; i++) {
            String text = "字".repeat(i == 0 ? 80 : paragraphChars);
            body.addObject().put("text", text);
        }
        return article;
    }

    private static JsonNode review(int paragraphs) {
        ObjectNode review = JSON.createObjectNode();
        review.put("pass", true);
        review.put("title_quote", "来源里的标题依据");
        ArrayNode quotes = review.putArray("paragraph_quotes");
        for (int i = 0; i < paragraphs; i++) quotes.add("逐段依据" + i);
        ObjectNode quality = review.putObject("quality");
        for (String field : new String[]{"hook", "clarity", "specificity", "insight",
            "emotional_pull", "readability", "platform_fit"}) {
            quality.put(field, 8);
        }
        quality.put("ai_smell", 1);
        quality.putArray("must_fix");
        quality.put("one_line_upgrade", "");
        return review;
    }

    /** 段数跟着证据卡走：卡少时不逼写稿连写同一张卡，卡多时也不超过档案上限。 */
    @Test
    void paragraphRangeFollowsEvidenceCardCount() {
        var standard = ArticleFormatProfile.standard();
        var few = standard.limitsFor(1500, 4);
        assertThat(few.minParagraphs()).isEqualTo(4);
        assertThat(few.maxParagraphs()).isEqualTo(standard.maxParagraphs());
        var many = standard.limitsFor(1500, 10);
        assertThat(many.minParagraphs()).isEqualTo(10);
        assertThat(many.maxParagraphs()).isEqualTo(standard.maxParagraphs());
        assertThat(standard.limitsFor(1500, 0)).isEqualTo(standard.limitsFor(1500));
    }
}
