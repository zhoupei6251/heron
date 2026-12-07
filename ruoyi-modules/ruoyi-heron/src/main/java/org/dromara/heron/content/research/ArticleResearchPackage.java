package org.dromara.heron.content.research;

import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.domain.HeronBusinessException;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 唯一传给写作环节的研究输入：按来源类型承载正文、数据条目、趋势条目或知识条目，
 * 以及可回看的证据定位。
 *
 * <p>不可变：列表字段在紧凑构造器里复制为不可变副本；内容哈希按全部载荷字段重算，
 * 同内容同哈希，改动任一字段哈希随之变化。数据集/趋势/知识包不携带新闻热度与榜序，
 * 也不伪造正文 HTML。
 *
 * <p>演进口径：写作环节只消费本对象；旧 {@link NewsArticleBody} 入口仅作兼容适配器，
 * 先落成新闻研究包再进入同一写作路径。
 */
public record ArticleResearchPackage(String sourceType, ResearchRef ref, String title,
                                     String bodyHtml, String bodyStatus, Double heat, Integer rank,
                                     DataEntry data, TrendEntry trend, List<KnowledgeEntry> knowledgeEntries,
                                     List<EvidenceItem> evidence, LocalDateTime fetchedAt,
                                     String contentHash) {

    /** 正文已抓取并保留在 bodyHtml。 */
    public static final String BODY_FETCHED = "FETCHED";
    /** 正文抓取失败；选题保留，不进入正文写作。 */
    public static final String BODY_FAILED = "FAILED";
    /** 只作选题线索，未抓正文。 */
    public static final String BODY_TOPIC_ONLY = "TOPIC_ONLY";
    /** 非新闻来源：没有正文 HTML。 */
    public static final String BODY_UNKNOWN = "UNKNOWN";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 数据集条目：编号、数据时间、窗口、单位、digest 与查询条件；快照原文可回看。 */
    public record DataEntry(String datasetId, String dataTime, String windowKey, String unit,
                             String metricKey, String digest, String queryCondition, String snapshotJson) { }

    /** 趋势条目：趋势来源、比较窗口、样本数、判定与可复核数据；趋势可信度不折算热度。 */
    public record TrendEntry(String trendSource, String compareWindow, int sampleCount, String verdict,
                             String metricKey, String unit, String verifiableJson) { }

    /** 知识条目：条目 ID、版本、引用、标题、正文摘录与过期状态。 */
    public record KnowledgeEntry(String entryId, String version, String citationUrl, String title,
                                 String plain, boolean expired) { }

    public ArticleResearchPackage {
        sourceType = SourceType.normalize(sourceType);
        if (ref == null) {
            throw new HeronBusinessException(400, "research_package_ref", "研究包缺少来源引用");
        }
        if (!sourceType.equals(ref.sourceType())) {
            throw new HeronBusinessException(400, "research_package_ref_mismatch",
                "研究包来源类型与引用不一致: " + sourceType + " / " + ref.sourceType());
        }
        title = blankToNull(title);
        bodyHtml = blankToNull(bodyHtml);
        bodyStatus = bodyStatus == null ? BODY_UNKNOWN : bodyStatus.strip();
        knowledgeEntries = knowledgeEntries == null ? List.of() : List.copyOf(knowledgeEntries);
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
        fetchedAt = fetchedAt == null ? LocalDateTime.now(java.time.ZoneOffset.UTC) : fetchedAt;

        // 热度/榜序是新闻线的原始观测，其他来源不得填 0 冒充。
        boolean news = SourceType.isNews(sourceType);
        if (!news && (heat != null || rank != null)) {
            throw new HeronBusinessException(400, "research_package_heat_reserved:news",
                "非新闻来源不携带热度或榜序: " + sourceType);
        }
        if (!news && bodyHtml != null) {
            throw new HeronBusinessException(400, "research_package_body_reserved:news",
                "非新闻来源不携带正文 HTML: " + sourceType);
        }
        if (news && data != null) {
            throw new HeronBusinessException(400, "research_package_data_reserved", "新闻研究包不携带数据集条目");
        }
        contentHash = computeHash(sourceType, ref, title, bodyHtml, bodyStatus, heat, rank, data, trend,
            knowledgeEntries, evidence, fetchedAt);
    }

    /** 新闻研究包：正文状态、榜序、原始热度与证据定位随包保留。 */
    public static ArticleResearchPackage news(ResearchRef ref, String title, String bodyHtml, String bodyStatus,
                                               Double heat, Integer rank, List<EvidenceItem> evidence,
                                               LocalDateTime fetchedAt) {
        return new ArticleResearchPackage(SourceType.NEWS, ref, title, bodyHtml, bodyStatus, heat, rank,
            null, null, List.of(), evidence, fetchedAt, null);
    }

    /** 数据集研究包：不填 heat/rank，快照 JSON 与查询条件可回看。 */
    public static ArticleResearchPackage dataset(ResearchRef ref, String title, DataEntry data,
                                                 List<EvidenceItem> evidence, LocalDateTime fetchedAt) {
        return new ArticleResearchPackage(SourceType.DATASET, ref, title, null, BODY_UNKNOWN, null, null,
            data, null, List.of(), evidence, fetchedAt, null);
    }

    /** 趋势研究包：比较窗口、样本数与可复核 JSON 随包保留，不折算新闻热度。 */
    public static ArticleResearchPackage trend(ResearchRef ref, String title, TrendEntry trendEntry,
                                                List<EvidenceItem> evidence, LocalDateTime fetchedAt) {
        return new ArticleResearchPackage(SourceType.TREND, ref, title, null, BODY_UNKNOWN, null, null,
            null, trendEntry, List.of(), evidence, fetchedAt, null);
    }

    /** 知识包研究包：条目、版本、引用与过期状态随包保留；缺包或过期由适配器在路由层排除。 */
    public static ArticleResearchPackage knowledge(ResearchRef ref, String title,
                                                   List<KnowledgeEntry> entries, List<EvidenceItem> evidence,
                                                   LocalDateTime fetchedAt) {
        return new ArticleResearchPackage(SourceType.KNOWLEDGE_PACK, ref, title, null, BODY_UNKNOWN, null, null,
            null, null, entries, evidence, fetchedAt, null);
    }

    /**
     * 兼容适配器：旧 {@link NewsArticleBody} 入口落成新闻研究包。
     * 新链路直接构造研究包；此方法只服务尚未切换到研究包的旧调用方。
     */
    public static ArticleResearchPackage fromNewsLegacy(NewsArticleBody body, String sourceItemId,
                                                        Integer rank, Double heat) {
        if (body == null) {
            throw new HeronBusinessException(400, "research_package_body", "新闻正文为空");
        }
        ResearchRef ref = ResearchRef.news(sourceItemId, body.url());
        String bodyStatus = body.html() == null || body.html().isBlank() ? BODY_FAILED : BODY_FETCHED;
        List<EvidenceItem> evidence = List.of(
            new EvidenceItem("url", body.url(), "正文链接", body.htmlSha256(), null),
            new EvidenceItem("item", sourceItemId, "来源条目", null, null));
        return news(ref, null, body.html(), bodyStatus, heat, rank, evidence, body.fetchedAt());
    }

    /** 是否可进入新闻正文写作；非新闻来源在对应证据闸落地前一律拒绝生成正文。 */
    public boolean newsBodyReadable() {
        return SourceType.isNews(sourceType) && bodyHtml != null && !bodyHtml.isBlank();
    }

    private static String computeHash(String sourceType, ResearchRef ref, String title, String bodyHtml,
                                      String bodyStatus, Double heat, Integer rank, DataEntry data,
                                      TrendEntry trend, List<KnowledgeEntry> knowledgeEntries,
                                      List<EvidenceItem> evidence, LocalDateTime fetchedAt) {
        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("sourceType", sourceType);
        canonical.put("sourceItemId", ref.sourceItemId());
        canonical.put("url", ref.url());
        canonical.put("datasetId", ref.datasetId());
        canonical.put("packageId", ref.packageId());
        canonical.put("version", ref.version());
        canonical.put("windowKey", ref.windowKey());
        canonical.put("title", title);
        canonical.put("bodyHtml", bodyHtml);
        canonical.put("bodyStatus", bodyStatus);
        canonical.put("heat", heat);
        canonical.put("rank", rank);
        canonical.put("data", data);
        canonical.put("trend", trend);
        canonical.put("knowledgeEntries", knowledgeEntries);
        canonical.put("evidence", evidence);
        canonical.put("fetchedAt", fetchedAt == null ? null : fetchedAt.toString());
        return DigestUtil.sha256Hex(JSON.writeValueAsString(canonical));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
