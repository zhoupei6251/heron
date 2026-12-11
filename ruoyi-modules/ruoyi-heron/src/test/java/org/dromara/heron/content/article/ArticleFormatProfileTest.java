package org.dromara.heron.content.article;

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
        assertThat(standard.minParagraphs()).isEqualTo(6);
        assertThat(standard.maxParagraphs()).isEqualTo(9);
        assertThat(standard.minBody()).isEqualTo(1300);
        assertThat(standard.maxBody()).isEqualTo(2800);
        assertThat(ArticleFormatProfile.resolve(null)).isSameAs(standard);
        assertThat(ArticleFormatProfile.resolve("  ")).isSameAs(standard);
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
        JsonNode article = article(5, 250);
        JsonNode review = review(5);

        ArticleQualityGate.Report standard = new ArticleQualityGate().evaluate(article, JSON.createObjectNode(),
            "来源正文", review, "标题", ArticleFormatProfile.standard().limits());
        ArticleQualityGate.Report breaking = new ArticleQualityGate().evaluate(article, JSON.createObjectNode(),
            "来源正文", review, "标题", ArticleFormatProfile.resolve("breaking-news").limits());

        assertThat(standard.hardViolations()).anyMatch(v -> v.contains("正文段数"));
        assertThat(standard.hardViolations()).anyMatch(v -> v.contains("正文不在"));
        assertThat(breaking.hardViolations()).noneMatch(v -> v.contains("正文段数"));
        assertThat(breaking.hardViolations()).noneMatch(v -> v.contains("正文不在"));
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
    void reviewPromptComposesTheFrozenFormatRubric() {
        ArticleFormatProfile standard = ArticleFormatProfile.standard();
        ArticleFormatProfile knowledge = ArticleFormatProfile.resolve("knowledge");

        String standardPrompt = ArticleAutoContent.reviewSystem(standard);
        String knowledgePrompt = ArticleAutoContent.reviewSystem(knowledge);
        assertThat(standardPrompt).contains("本次审稿格式：standard");
        assertThat(knowledgePrompt).contains("本次审稿格式：knowledge");
        assertThat(knowledgePrompt).contains("不要求");
        assertThat(knowledgePrompt).isNotEqualTo(standardPrompt);
        assertThat(knowledgePrompt).doesNotContain("<!-- EDITORIAL-RUBRIC -->");
        assertThat(ArticleAutoContent.localReviewSystem(knowledge))
            .contains("局部修订").contains("本次审稿格式：knowledge");
    }

    @Test
    void gatePolicyChangesEditorialScoreForSameReview() {
        JsonNode article = article(6, 250);
        JsonNode review = review(6);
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
            String text = "字".repeat(i == 0 ? 140 : paragraphChars);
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
}
