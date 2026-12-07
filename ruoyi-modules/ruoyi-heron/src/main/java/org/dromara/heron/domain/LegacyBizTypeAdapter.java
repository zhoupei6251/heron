package org.dromara.heron.domain;

import org.dromara.heron.domain.enums.ProductionBizType;

/**
 * ContentBrief 与 legacy {@link ProductionBizType} 的唯一映射点。
 *
 * <p>新代码不直接写 {@code ProductionBizType}；历史入口、数据库字段和队列仍用它。
 * 映射只做“语义等价”，不猜来源：{@code vibe_video} 没有具体来源，不能反向映射。
 */
public final class LegacyBizTypeAdapter {

    private LegacyBizTypeAdapter() {
    }

    public static ProductionBizType toLegacy(ContentBrief brief) {
        if (brief == null) {
            throw new IllegalArgumentException("contentBrief 不能为空");
        }
        return switch (brief.source()) {
            case news -> ProductionBizType.news_explainer;
            case dataset -> ProductionBizType.data_board;
            case trend -> ProductionBizType.trend_insight;
            case knowledge_pack -> ProductionBizType.knowledge_explainer;
        };
    }

    public static ContentBrief fromLegacy(ProductionBizType type) {
        if (type == null) {
            throw new IllegalArgumentException("bizType 不能为空");
        }
        return switch (type) {
            case news_explainer -> new ContentBrief(ContentBrief.Source.news, ContentBrief.Format.video,
                ContentBrief.Mode.template, ContentBrief.RiskTier.medium);
            case data_board -> new ContentBrief(ContentBrief.Source.dataset, ContentBrief.Format.video,
                ContentBrief.Mode.template, ContentBrief.RiskTier.medium);
            case trend_insight -> new ContentBrief(ContentBrief.Source.trend, ContentBrief.Format.video,
                ContentBrief.Mode.template, ContentBrief.RiskTier.medium);
            case knowledge_explainer -> new ContentBrief(ContentBrief.Source.knowledge_pack, ContentBrief.Format.video,
                ContentBrief.Mode.template, ContentBrief.RiskTier.high);
            // 图文 V3 统一从新闻候选进入，格式是 article；riskTier 取 high，因为要过引用核验与双审。
            case article_v3 -> new ContentBrief(ContentBrief.Source.news, ContentBrief.Format.article,
                ContentBrief.Mode.template, ContentBrief.RiskTier.high);
            case vibe_video, music_video -> throw new IllegalArgumentException("统一队列/音乐线没有具体内容来源：" + type);
        };
    }
}
