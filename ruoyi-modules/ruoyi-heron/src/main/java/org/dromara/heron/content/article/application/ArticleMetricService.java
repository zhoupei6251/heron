package org.dromara.heron.content.article.application;

import cn.hutool.core.util.IdUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronArticleMetric;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronArticlePublication;
import org.dromara.heron.domain.HeronArticleStrategyStat;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronArticleMetricMapper;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticlePublicationMapper;
import org.dromara.heron.persistence.mapper.HeronArticleStrategyStatMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 指标分窗采集、解释性归因与策略统计；小样本只报告，不自动改 Prompt。 */
@Service
@RequiredArgsConstructor
public class ArticleMetricService {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> WINDOWS = Set.of("1h", "24h", "72h", "7d");
    private static final Set<String> SOURCES = Set.of("API", "EXPORT", "MANUAL");
    private static final List<String> NUMERIC = List.of("views", "impressions", "clicks", "ctr", "avgRead",
        "completionRate", "likes", "comments", "shares", "follows");
    private final HeronArticleMetricMapper metrics;
    private final HeronArticlePublicationMapper publications;
    private final HeronArticleProjectMapper projects;
    private final HeronArticleStrategyStatMapper stats;

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleMetric capture(long publicationId, String windowKey, JsonNode metricJson,
                                      String sourceType, long actor) {
        HeronArticlePublication publication = publications.selectById(publicationId);
        if (publication == null) throw new HeronBusinessException(404, "article_publication_not_found", "发布记录不存在");
        String window = windowKey == null ? "" : windowKey.strip();
        String source = sourceType == null ? "MANUAL" : sourceType.strip().toUpperCase();
        if (!WINDOWS.contains(window) || !SOURCES.contains(source)) {
            throw new HeronBusinessException(400, "article_metric_invalid", "指标窗口或来源不合法");
        }
        if (metricJson == null || !metricJson.isObject()) {
            throw new HeronBusinessException(400, "article_metric_invalid", "指标必须是 JSON 对象");
        }
        for (String field : NUMERIC) {
            JsonNode value = metricJson.get(field);
            if (value != null && !value.isNull() && (!value.isNumber() || value.asDouble() < 0)) {
                throw new HeronBusinessException(400, "article_metric_invalid", "指标 " + field + " 必须是非负数");
            }
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronArticleMetric row = new HeronArticleMetric();
        row.setId(IdUtil.getSnowflakeNextId());
        row.setPublicationId(publicationId);
        row.setCapturedAt(now);
        row.setWindowKey(window);
        row.setMetricJson(metricJson.toString());
        row.setSourceType(source);
        row.setCreateBy(actor);
        row.setUpdateBy(actor);
        row.setCreateTime(now);
        row.setUpdateTime(now);
        metrics.insert(row);
        return row;
    }

    public List<HeronArticleMetric> list(long publicationId) {
        return metrics.selectList(QueryBuilder.lambda(HeronArticleMetric.class)
            .eq(HeronArticleMetric::getPublicationId, publicationId)
            .orderByDesc(HeronArticleMetric::getCapturedAt).build());
    }

    public HeronArticlePublication publication(long publicationId) {
        HeronArticlePublication publication = publications.selectById(publicationId);
        if (publication == null) {
            throw new HeronBusinessException(404, "article_publication_not_found", "发布记录不存在");
        }
        return publication;
    }

    public List<PublicationView> overview(long projectId) {
        List<HeronArticlePublication> rows = publications.selectList(QueryBuilder.lambda(HeronArticlePublication.class)
            .eq(HeronArticlePublication::getProjectId, projectId)
            .orderByDesc(HeronArticlePublication::getPublishedAt).build());
        List<PublicationView> result = new ArrayList<>();
        for (HeronArticlePublication publication : rows) {
            Map<String, JsonNode> latest = new LinkedHashMap<>();
            for (String window : WINDOWS) {
                HeronArticleMetric metric = latest(publication.getId(), window);
                if (metric != null) latest.put(window, JSON.readTree(metric.getMetricJson()));
            }
            result.add(new PublicationView(publication, latest));
        }
        return result;
    }

    /** 按角度特征聚合 24h 表现；样本不足明确返回 INSUFFICIENT_SAMPLE。 */
    @Transactional(rollbackFor = Exception.class)
    public List<StrategyView> refreshStrategyStats() {
        List<HeronArticlePublication> rows = publications.selectList(QueryBuilder.lambda(HeronArticlePublication.class)
            .orderByDesc(HeronArticlePublication::getPublishedAt).last("LIMIT 2000").build());
        Map<String, List<Double>> viewsByAngle = new LinkedHashMap<>();
        Map<String, List<Double>> completionByAngle = new LinkedHashMap<>();
        for (HeronArticlePublication publication : rows) {
            HeronArticleProject project = projects.selectById(publication.getProjectId());
            String angle = project == null || project.getAngleHash() == null ? "UNKNOWN" : project.getAngleHash();
            HeronArticleMetric metric = latest(publication.getId(), "24h");
            if (metric == null) continue;
            JsonNode json = JSON.readTree(metric.getMetricJson());
            if (json.hasNonNull("views") && json.get("views").isNumber()) {
                viewsByAngle.computeIfAbsent(angle, ignored -> new ArrayList<>()).add(json.get("views").asDouble());
            }
            if (json.hasNonNull("completionRate") && json.get("completionRate").isNumber()) {
                completionByAngle.computeIfAbsent(angle, ignored -> new ArrayList<>()).add(json.get("completionRate").asDouble());
            }
        }
        List<StrategyView> result = new ArrayList<>();
        for (var entry : viewsByAngle.entrySet()) {
            List<Double> views = entry.getValue();
            List<Double> completion = completionByAngle.getOrDefault(entry.getKey(), List.of());
            Map<String, Object> metricStats = new LinkedHashMap<>();
            metricStats.put("views", distribution(views));
            metricStats.put("completionRate", distribution(completion));
            metricStats.put("missingRate", rows.isEmpty() ? 1.0 : 1.0 - (double) views.size() / rows.size());
            String confidence = views.size() < 5 ? "INSUFFICIENT_SAMPLE" : "DESCRIPTIVE_ONLY";
            upsert("v2", "angleHash", entry.getKey(), "24h", views.size(), metricStats, confidence);
            result.add(new StrategyView(entry.getKey(), views.size(), metricStats, confidence));
        }
        return result;
    }

    public List<HeronArticleStrategyStat> strategyStats() {
        return stats.selectList(QueryBuilder.lambda(HeronArticleStrategyStat.class)
            .orderByDesc(HeronArticleStrategyStat::getUpdatedAt).last("LIMIT 200").build());
    }

    private void upsert(String strategyVersion, String featureKey, String featureValue, String window,
                        int sampleSize, Map<String, Object> metricStats, String confidence) {
        HeronArticleStrategyStat row = stats.selectOne(QueryBuilder.lambda(HeronArticleStrategyStat.class)
            .eq(HeronArticleStrategyStat::getStrategyVersion, strategyVersion)
            .eq(HeronArticleStrategyStat::getFeatureKey, featureKey)
            .eq(HeronArticleStrategyStat::getFeatureValue, featureValue)
            .eq(HeronArticleStrategyStat::getWindowKey, window).build());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (row == null) {
            row = new HeronArticleStrategyStat();
            row.setId(IdUtil.getSnowflakeNextId());
            row.setStrategyVersion(strategyVersion);
            row.setFeatureKey(featureKey);
            row.setFeatureValue(featureValue);
            row.setWindowKey(window);
            row.setCreateTime(now);
            row.setCreateBy(0L);
        }
        row.setSampleSize(sampleSize);
        row.setMetricStats(JSON.writeValueAsString(metricStats));
        row.setConfidenceJson("{\"level\":\"" + confidence + "\"}");
        row.setUpdatedAt(now);
        row.setUpdateTime(now);
        row.setUpdateBy(0L);
        if (row.getCreateTime() == null) row.setCreateTime(now);
        if (stats.selectById(row.getId()) == null) stats.insert(row); else stats.updateById(row);
    }

    private HeronArticleMetric latest(long publicationId, String window) {
        return metrics.selectOne(QueryBuilder.lambda(HeronArticleMetric.class)
            .eq(HeronArticleMetric::getPublicationId, publicationId)
            .eq(HeronArticleMetric::getWindowKey, window)
            .orderByDesc(HeronArticleMetric::getCapturedAt).last("LIMIT 1").build());
    }

    private static Map<String, Object> distribution(List<Double> values) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (values.isEmpty()) {
            result.put("n", 0);
            return result;
        }
        List<Double> sorted = values.stream().sorted(Comparator.naturalOrder()).toList();
        result.put("n", sorted.size());
        result.put("median", percentile(sorted, 0.5));
        result.put("p25", percentile(sorted, 0.25));
        result.put("p75", percentile(sorted, 0.75));
        return result;
    }

    private static double percentile(List<Double> sorted, double p) {
        if (sorted.size() == 1) return sorted.getFirst();
        double position = p * (sorted.size() - 1);
        int low = (int) Math.floor(position);
        int high = (int) Math.ceil(position);
        if (low == high) return sorted.get(low);
        return sorted.get(low) + (sorted.get(high) - sorted.get(low)) * (position - low);
    }

    public record PublicationView(HeronArticlePublication publication, Map<String, JsonNode> metrics) {
    }

    public record StrategyView(String angleHash, int sampleSize, Map<String, Object> metricStats, String confidence) {
    }
}
