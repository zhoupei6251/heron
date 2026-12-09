package org.dromara.heron.content.article;

import java.util.Locale;

/**
 * 按选题形态选择文章格式：只做可解释的确定性规则，不让模型在写稿时临时改结构。
 *
 * <p>显式指定的格式优先；没有指定时才走这里。规则只看标题、题材与角度，
 * 不读取账号画像（账号适配是选题评分，不是文章结构）。
 */
public final class ArticleFormatSelector {

    /** 规则版本进入 Run 输入说明，规则调整时已有 Run 不受影响。 */
    public static final String VERSION = "article-format-selector/1";

    private ArticleFormatSelector() { }

    public static String select(String title, String category, String angle) {
        String text = ((title == null ? "" : title) + " " + (angle == null ? "" : angle))
            .toLowerCase(Locale.ROOT);
        if (text.contains("突发") || text.contains("刚刚") || text.contains("紧急")
            || text.contains("宣布") || text.contains("下线") || text.contains("召回")) {
            return "breaking-news";
        }
        if (text.contains("数据") || text.contains("统计") || text.contains("报告")
            || text.contains("增长") || text.contains("下跌") || text.contains("对比")) {
            return "data-story";
        }
        if (text.contains("行业") || text.contains("产业") || text.contains("市场")
            || text.contains("供应链") || text.contains("格局")) {
            return "industry-analysis";
        }
        if (text.contains("如何") || text.contains("怎么") || text.contains("指南")
            || text.contains("步骤") || text.contains("清单") || text.contains("避坑")) {
            return "practical-guide";
        }
        if (text.contains("为什么") || text.contains("原理") || text.contains("机制")
            || text.contains("背后") || text.contains("原因")) {
            return "deep-explainer";
        }
        if (text.contains("观点") || text.contains("评论") || text.contains("意味着")
            || text.contains("值得") || text.contains("该不该")) {
            return "opinion";
        }
        return "knowledge".equalsIgnoreCase(category) ? "knowledge" : ArticleFormatProfile.DEFAULT_ID;
    }
}
