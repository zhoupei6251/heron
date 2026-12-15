package org.dromara.heron.article.quality;

import java.util.Locale;

/**
 * 按选题形态选择文章格式：只做可解释的确定性规则，不让模型在写稿时临时改结构。
 *
 * <p>显式指定的格式优先；没有指定时才走这里。规则来自格式档案资源的 {@code select} 块
 * （关键词与分类映射），按优先级匹配；都不命中落默认档案。规则调整改资源即可。
 */
public final class ArticleFormatSelector {

    /** 规则版本进入 Run 输入说明，规则调整时已有 Run 不受影响。 */
    public static final String VERSION = "article-format-selector/3";

    private ArticleFormatSelector() { }

    public static String select(String title, String category, String angle) {
        return select(title, category, angle, null);
    }

    /**
     * 带证据来源类型的选择：数据集/趋势/知识包的证据形态先决定结构，再看标题关键词与分类。
     * 新闻（或未知来源）不匹配任何 {@code sourceTypes}，行为与三参版本一致。
     */
    public static String select(String title, String category, String angle, String sourceType) {
        String normalizedSource = sourceType == null ? "" : sourceType.strip().toLowerCase(Locale.ROOT);
        if (!normalizedSource.isEmpty()) {
            for (ArticleFormatProfile.SelectionRule rule : ArticleFormatProfile.selectionRules()) {
                if (rule.sourceTypes().contains(normalizedSource)) return rule.id();
            }
        }
        String text = ((title == null ? "" : title) + " " + (angle == null ? "" : angle))
            .toLowerCase(Locale.ROOT);
        String normalizedCategory = category == null ? "" : category.strip().toLowerCase(Locale.ROOT);
        for (ArticleFormatProfile.SelectionRule rule : ArticleFormatProfile.selectionRules()) {
            if (rule.keywords().stream().anyMatch(text::contains)) return rule.id();
        }
        for (ArticleFormatProfile.SelectionRule rule : ArticleFormatProfile.selectionRules()) {
            if (rule.categories().stream().anyMatch(normalizedCategory::equals)) return rule.id();
        }
        return ArticleFormatProfile.DEFAULT_ID;
    }
}
