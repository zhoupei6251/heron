package org.dromara.heron.video.evidence.trend;

import org.dromara.heron.content.research.SourceType;
import org.dromara.heron.content.research.ResearchSupport;
import org.dromara.heron.content.research.TopicSourceDraft;
import org.dromara.heron.content.research.SignalDraft;
import org.dromara.heron.content.research.EvidenceItem;
import org.dromara.heron.content.research.ArticleResearchPackage;
import org.dromara.heron.content.research.TopicSourceAdapter;
import org.dromara.heron.content.research.ResearchRef;
import org.dromara.heron.content.research.ResearchOutcome;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.video.evidence.dataset.DatasetAdapter;
import org.dromara.heron.video.evidence.dataset.DatasetFetchService;
import org.dromara.heron.video.evidence.trend.TrendAnalysis;
import org.dromara.heron.domain.HeronBusinessException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 趋势研究适配器：依据既有数据集快照做确定性趋势判定，不抓实时网页。
 *
 * <p>保留趋势来源、比较窗口、样本数与可复核的 trend/1 数据；趋势可信度（verdict）
 * 只写进证据与元数据，不折算成新闻热度，也不填榜序。数据集快照不可用时抛
 * {@code research_source_unsupported:trend}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TrendResearchAdapter implements TopicSourceAdapter {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int DEFAULT_POINTS = 30;

    private final DatasetFetchService fetchService;

    @Override
    public String sourceType() {
        return SourceType.TREND;
    }

    @Override
    public ResearchOutcome resolve(ResearchRef ref, JsonNode input) {
        String sourceKey = ref.datasetId();
        if (sourceKey == null) {
            throw ResearchSupport.unsupported(SourceType.TREND, "趋势研究引用缺少数据集定位 datasetId");
        }
        if (fetchService == null) {
            throw ResearchSupport.unsupported(SourceType.TREND, "趋势依据的数据集取数能力未接入: " + sourceKey);
        }
        DatasetAdapter adapter;
        try {
            adapter = fetchService.adapterFor(sourceKey);
        } catch (HeronBusinessException e) {
            throw ResearchSupport.unsupported(SourceType.TREND, "趋势依据的数据集适配器不可用: " + sourceKey, e);
        }
        if (adapter == null) {
            throw ResearchSupport.unsupported(SourceType.TREND, "趋势依据的数据集还没有适配器: " + sourceKey);
        }

        int points = input == null ? DEFAULT_POINTS : Math.max(1, input.path("windowPoints").asInt(DEFAULT_POINTS));
        JsonNode snapshot = fetchService.snapshot(sourceKey, points);
        ObjectNode trend = TrendAnalysis.analyze(snapshot);

        String metricKey = trend.path("metric").path("key").asString(null);
        String unit = trend.path("metric").path("unit").asString(null);
        String compareWindow = compareWindow(trend);
        int sampleCount = trend.path("points").asInt(0);
        String verdict = trend.path("verdict").asString(null);
        String sourceUrl = snapshot.path("source_url").asString(null);
        String sourceName = snapshot.path("source_name").asString(null);

        ArticleResearchPackage.TrendEntry trendEntry = new ArticleResearchPackage.TrendEntry(
            sourceKey, compareWindow, sampleCount, verdict, metricKey, unit, trend.toString());

        EvidenceItem evidence = new EvidenceItem("artifact", sourceKey, "趋势判定", verdict, compareWindow);
        ArticleResearchPackage pkg = ArticleResearchPackage.trend(ref, sourceName, trendEntry,
            List.of(evidence), LocalDateTime.now(ZoneOffset.UTC));

        TopicSourceDraft source = new TopicSourceDraft(SourceType.TREND, sourceKey, sourceName, sourceUrl,
            sourceName, null, null, ArticleResearchPackage.BODY_UNKNOWN, null);

        ObjectNode metadata = JSON.createObjectNode();
        metadata.put("verdict", verdict);
        metadata.put("points", sampleCount);
        List<SignalDraft> signals = List.of(new SignalDraft("TREND", metricKey, unit, compareWindow,
            null, "trend/1", metadata.toString()));
        log.debug("趋势研究解析完成 sourceKey={} verdict={} samples={}", sourceKey, verdict, sampleCount);
        return new ResearchOutcome(pkg, source, signals);
    }

    private static String compareWindow(ObjectNode trend) {
        JsonNode period = trend.path("period");
        String from = period.path("from").asString("");
        String to = period.path("to").asString("");
        if (from.isBlank() && to.isBlank()) return null;
        return from + ".." + to;
    }
}
