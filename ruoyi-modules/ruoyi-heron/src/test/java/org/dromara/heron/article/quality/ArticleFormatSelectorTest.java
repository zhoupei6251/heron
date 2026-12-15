package org.dromara.heron.article.quality;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 自动格式只做可解释规则：显式指定优先，规则按题材形态落档。 */
class ArticleFormatSelectorTest {

    @Test
    void selectsBreakingNewsForUrgentTitle() {
        assertThat(ArticleFormatSelector.select("突发：某平台宣布下线旧接口", "technology", null))
            .isEqualTo("breaking-news");
    }

    @Test
    void selectsDataStoryForDataAngle() {
        assertThat(ArticleFormatSelector.select("这组数据说明了什么", "technology", "对比三个季度的增长率"))
            .isEqualTo("data-story");
    }

    @Test
    void selectsPracticalGuideForHowTo() {
        assertThat(ArticleFormatSelector.select("如何检查家里的充电器", "life", "步骤与避坑清单"))
            .isEqualTo("practical-guide");
    }

    @Test
    void fallsBackToKnowledgeByCategory() {
        assertThat(ArticleFormatSelector.select("一个冷知识", "knowledge", null)).isEqualTo("knowledge");
        assertThat(ArticleFormatSelector.select("一个冷知识", "科普", null)).isEqualTo("knowledge");
    }

    @Test
    void rulesComeFromTheFormatResource() {
        // 规则来自 article-formats.json：去掉关键词命中后，分类映射仍能选中 knowledge。
        assertThat(ArticleFormatProfile.selectionRules()).isNotEmpty();
        assertThat(ArticleFormatProfile.selectionRules())
            .anyMatch(rule -> "knowledge".equals(rule.id()) && rule.categories().contains("科普"));
    }

    @Test
    void nonNewsEvidenceShapePicksFormatBeforeTitleKeywords() {
        // 证据形态先决定结构：知识包即便标题带「如何」也按 knowledge 写，数据集/趋势按 data-story。
        assertThat(ArticleFormatSelector.select("如何理解睡眠债", null, null, "knowledge_pack")).isEqualTo("knowledge");
        assertThat(ArticleFormatSelector.select("某城市房价走势", null, null, "dataset")).isEqualTo("data-story");
        assertThat(ArticleFormatSelector.select("某城市房价走势", null, null, "trend")).isEqualTo("data-story");
    }

    @Test
    void newsSourceTypeKeepsTitleAndCategoryRules() {
        assertThat(ArticleFormatSelector.select("突发：某平台宣布下线旧接口", "technology", null, "news"))
            .isEqualTo("breaking-news");
        assertThat(ArticleFormatSelector.select("某公司更新了产品页面", "technology", null, "news"))
            .isEqualTo(ArticleFormatProfile.DEFAULT_ID);
    }

    @Test
    void fallsBackToStandardWhenNoRuleMatches() {
        assertThat(ArticleFormatSelector.select("某公司更新了产品页面", "technology", "读者会受什么影响"))
            .isEqualTo(ArticleFormatProfile.DEFAULT_ID);
    }
}
