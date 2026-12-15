package org.dromara.heron.intake.research;

import org.dromara.heron.domain.HeronBusinessException;

/**
 * 研究来源类型的闭集常量。
 *
 * <p>命名必须明确对应来源业务线：{@code news} / {@code dataset} / {@code trend} /
 * {@code knowledge_pack}，禁止 {@code auto}、{@code news} 之外的泛化别名。
 * 适配器、错误码、信号类型与研究包都按这四个取值归因。
 */
public final class SourceType {

    /** 新闻正文：抓 HTML，正文状态、榜序、原始热度与证据定位随包保留。 */
    public static final String NEWS = "news";
    /** 数据集：数据集编号、数据时间、窗口、单位、digest 与查询条件；不伪造热度/榜序。 */
    public static final String DATASET = "dataset";
    /** 趋势：趋势来源、比较窗口、样本数与可复核数据；趋势可信度不作为新闻热度。 */
    public static final String TREND = "trend";
    /** 知识包：包编号、条目 ID、版本、引用与过期状态；缺包或过期直接排除路由。 */
    public static final String KNOWLEDGE_PACK = "knowledge_pack";

    private SourceType() {
    }

    /** 归一化来源类型；空值按新闻兼容旧链路，未登记的取值直接拒绝，不静默降级。 */
    public static String normalize(String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(java.util.Locale.ROOT);
        return switch (value) {
            case "", NEWS -> NEWS;
            case DATASET, TREND, KNOWLEDGE_PACK -> value;
            default -> throw new HeronBusinessException(400, "research_source_type",
                "未知研究来源类型: " + raw);
        };
    }

    /** 是否为新闻正文来源；只有新闻允许走 HTML 抓取。 */
    public static boolean isNews(String sourceType) {
        return NEWS.equals(sourceType);
    }

    /**
     * 主题来源/决策里的来源形态归一化为四个研究来源类型。
     *
     * <p>主题接入按上游形态写大写取值（HOT/RSS/NEWS、DATA/DATASET、TREND、KNOWLEDGE 等），
     * 启动入口读决策时先落到规范值；未登记取值直接拒绝，不静默降级成新闻。
     */
    public static String fromTopicSource(String raw) {
        String value = raw == null ? "" : raw.trim().toUpperCase(java.util.Locale.ROOT);
        return switch (value) {
            case "", "NEWS", "HOT", "RSS", "NEWS_EXPLAINER" -> NEWS;
            case "DATASET", "DATA", "DATA_BOARD" -> DATASET;
            case "TREND" -> TREND;
            case "KNOWLEDGE_PACK", "KNOWLEDGE" -> KNOWLEDGE_PACK;
            default -> throw new HeronBusinessException(400, "research_source_type",
                "未知研究来源类型: " + raw);
        };
    }
}
