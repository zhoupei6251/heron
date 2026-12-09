package org.dromara.heron.content.article.application;

import cn.hutool.core.util.IdUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.content.strategy.MetricCapturePlanner;
import org.dromara.heron.content.strategy.StrategyDimensions;
import org.dromara.heron.domain.HeronArticleMetric;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronArticlePublication;
import org.dromara.heron.domain.HeronArticleStrategyStat;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronTopicDecision;
import org.dromara.heron.persistence.mapper.HeronArticleMetricMapper;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticlePublicationMapper;
import org.dromara.heron.persistence.mapper.HeronArticleStrategyStatMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.dromara.heron.persistence.mapper.HeronTopicDecisionMapper;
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
    private final HeronTopicDecisionMapper decisions;
    private final HeronArticleVersionMapper articleVersions;

    /** 按发布时间生成 24h / 72h / 7d 三个采集时点；发布事实缺失时拒绝计划。 */
    public List<MetricCapturePlanner.CaptureWindow> planFor(long publicationId) {
        HeronArticlePublication publication = publications.selectById(publicationId);
        if (publication == null) throw new HeronBusinessException(404, "article_publication_not_found", "发布记录不存在");
        if (publication.getPublishedAt() == null) {
            throw new HeronBusinessException(400, "article_publication_not_published", "还没有发布时间，无法生成采集计划");
        }
        return MetricCapturePlanner.plan(publication.getPublishedAt());
    }

    /**
     * 回溯图文身份：Publication → Project → TopicDecision，带上稿件版本的画像版本。
     * 缺环节的字段标 {@link StrategyDimensions#MISSING}，不猜、不抛错。
     */
    public ArticleTraceback traceback(long publicationId) {
        HeronArticlePublication publication = publications.selectById(publicationId);
        if (publication == null) throw new HeronBusinessException(404, "article_publication_not_found", "发布记录不存在");
        HeronArticleProject project = publication.getProjectId() == null ? null : projects.selectById(publication.getProjectId());
        HeronTopicDecision decision = project != null && project.getTopicDecisionId() != null
            ? decisions.selectById(project.getTopicDecisionId()) : null;
        HeronArticleVersion version = publication.getVersionId() == null ? null : articleVersions.selectById(publication.getVersionId());

        String accountId = decision != null && decision.getAccountId() != null ? decision.getAccountId()
            : project != null ? project.getAccountId() : publication.getAccountId();
        String angleHash = decision != null && decision.getAngleHash() != null ? decision.getAngleHash()
            : project != null ? project.getAngleHash() : null;
        String routeKey = decision == null ? null : decision.getRouteKey();
        String profileVersion = version == null ? null : version.getAccountProfileVersion();
        return new ArticleTraceback(publicationId, StrategyDimensions.orMissing(accountId),
            StrategyDimensions.orMissing(angleHash), StrategyDimensions.orMissing(profileVersion),
            StrategyDimensions.orMissing(routeKey), decision != null);
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleMetric capture(long publicationId, String windowKey, JsonNode metricJson,
                                      String sourceType, String rawRef, long actor) {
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
        String idempotencyKey = MetricCapturePlanner.idempotencyKey("article", publicationId, window,
            publication.getPublishedAt(), now, source);
        // 幂等：同窗口同来源同采集时点桶只落一行；重复采集直接返回已有记录。
        HeronArticleMetric existing = metrics.selectOne(QueryBuilder.lambda(HeronArticleMetric.class)
            .eq(HeronArticleMetric::getIdempotencyKey, idempotencyKey).last("LIMIT 1").build());
        if (existing != null) {
            return existing;
        }
        HeronArticleMetric row = new HeronArticleMetric();
        row.setId(IdUtil.getSnowflakeNextId());
        row.setPublicationId(publicationId);
        row.setCapturedAt(now);
        row.setWindowKey(window);
        row.setMetricJson(metricJson.toString());
        row.setSourceType(source);
        row.setIdempotencyKey(idempotencyKey);
        row.setRawRef(rawRef == null ? null : rawRef.strip());
        row.setCreateBy(actor);
        row.setUpdateBy(actor);
        row.setCreateTime(now);
        row.setUpdateTime(now);
        metrics.insert(row);
        return row;
    }

    /**
     * 导入平台导出的 CSV：逐行校验归属后按 EXPORT 来源入库，幂等键与手工采集共用。
     *
     * <p>单行失败不回滚其他行，但一行都没成功时整体报错，避免“导入成功 0 条”。
     */
    @Transactional(rollbackFor = Exception.class)
    public ImportResult importCsv(java.io.InputStream input, long actor, boolean admin) {
        List<ArticleMetricCsv.Row> rows = ArticleMetricCsv.parse(input);
        int imported = 0;
        int skipped = 0;
        List<String> errors = new ArrayList<>();
        for (ArticleMetricCsv.Row row : rows) {
            HeronArticlePublication publication = publications.selectById(row.publicationId());
            if (publication == null || publication.getProjectId() == null) {
                errors.add("发布记录不存在：" + row.publicationId());
                continue;
            }
            HeronArticleProject project = projects.selectById(publication.getProjectId());
            if (project == null || (!admin
                && (project.getCreateBy() == null || project.getCreateBy() != actor))) {
                errors.add("无权限导入发布记录：" + row.publicationId());
                continue;
            }
            try {
                capture(row.publicationId(), row.windowKey(), row.metrics(), "EXPORT", "csv", actor);
                imported++;
            } catch (HeronBusinessException e) {
                skipped++;
                if (errors.size() < 20) errors.add("发布 " + row.publicationId() + "：" + e.getMessage());
            }
        }
        if (imported == 0) {
            throw new HeronBusinessException(400, "article_metric_csv",
                "CSV 没有成功导入任何行：" + String.join("；", errors.stream().limit(5).toList()));
        }
        return new ImportResult(imported, skipped, List.copyOf(errors));
    }

    public List<HeronArticleMetric> list(long publicationId) {        return metrics.selectList(QueryBuilder.lambda(HeronArticleMetric.class)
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

    /** CSV 导入结果：成功、跳过与可读错误；错误最多保留 20 条。 */
    public record ImportResult(int imported, int skipped, List<String> errors) {
    }

    /** 图文身份回溯结果；断链字段为 {@link StrategyDimensions#MISSING}。 */
    public record ArticleTraceback(Long publicationId, String accountId, String angleHash,
                                   String accountProfileVersion, String routeKey, boolean decisionPresent) {
    }
}
