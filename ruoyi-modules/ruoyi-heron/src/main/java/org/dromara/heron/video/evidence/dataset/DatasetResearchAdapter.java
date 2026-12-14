package org.dromara.heron.video.evidence.dataset;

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
import org.dromara.heron.domain.HeronBusinessException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 数据集研究适配器：读既有数据源快照，不发起 HTML 网页抓取。
 *
 * <p>保留 datasetId、数据时间、窗口、单位、digest 与查询条件；快照 JSON 原样入包可回看。
 * 不填 heat/rank，也不把数据量级折算成新闻热度。注册表没有对应适配器或能力未落地时，
 * 抛 {@code research_source_unsupported:dataset}，由路由排除该来源。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DatasetResearchAdapter implements TopicSourceAdapter {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int DEFAULT_POINTS = 30;

    private final DatasetFetchService fetchService;

    @Override
    public String sourceType() {
        return SourceType.DATASET;
    }

    @Override
    public ResearchOutcome resolve(ResearchRef ref, JsonNode input) {
        String sourceKey = ref.datasetId();
        if (sourceKey == null) {
            throw ResearchSupport.unsupported(SourceType.DATASET, "数据集研究引用缺少 datasetId");
        }
        if (fetchService == null) {
            throw ResearchSupport.unsupported(SourceType.DATASET, "数据集取数能力未接入: " + sourceKey);
        }
        DatasetAdapter adapter;
        try {
            adapter = fetchService.adapterFor(sourceKey);
        } catch (HeronBusinessException e) {
            throw ResearchSupport.unsupported(SourceType.DATASET, "数据集适配器不可用: " + sourceKey, e);
        }
        if (adapter == null) {
            throw ResearchSupport.unsupported(SourceType.DATASET, "数据集还没有适配器: " + sourceKey);
        }

        int points = input == null ? DEFAULT_POINTS : Math.max(1, input.path("windowPoints").asInt(DEFAULT_POINTS));
        JsonNode snapshot = fetchService.snapshot(sourceKey, points);

        String metricKey = snapshot.path("metric").path("key").asString(null);
        String unit = snapshot.path("metric").path("unit").asString(null);
        String cadence = ResearchSupport.blankToNull(snapshot.path("cadence").asString(null));
        String digest = snapshot.path("data_sha256").asString(null);
        String dataTime = snapshot.path("retrieved_at").asString(null);
        String sourceUrl = snapshot.path("source_url").asString(null);
        String sourceName = snapshot.path("source_name").asString(null);
        String timeRange = timeRange(snapshot);
        String queryCondition = "limit=" + points;
        String windowKey = ref.windowKey() != null ? ref.windowKey() : cadence;

        ArticleResearchPackage.DataEntry data = new ArticleResearchPackage.DataEntry(
            sourceKey, dataTime, windowKey, unit, metricKey, digest, queryCondition, snapshot.toString());

        LocalDateTime fetchedAt = ResearchSupport.isoToLocal(dataTime);
        EvidenceItem evidence = new EvidenceItem("artifact", sourceKey, "数据集快照", digest, timeRange);
        ArticleResearchPackage pkg = ArticleResearchPackage.dataset(ref, sourceName, data,
            List.of(evidence), fetchedAt);

        TopicSourceDraft source = new TopicSourceDraft(SourceType.DATASET, sourceKey, sourceName, sourceUrl,
            sourceName, null, null, ArticleResearchPackage.BODY_UNKNOWN, null);

        ObjectNode metadata = JSON.createObjectNode();
        metadata.put("shape", snapshot.path("shape").asString(""));
        metadata.put("points", snapshot.path("rows").size());
        metadata.put("digest", digest);
        List<SignalDraft> signals = List.of(new SignalDraft("DATA", metricKey, unit, windowKey,
            null, "dataset/1", metadata.toString()));
        log.debug("数据集研究解析完成 sourceKey={} points={} digest={}", sourceKey, points, digest);
        return new ResearchOutcome(pkg, source, signals);
    }

    private static String timeRange(JsonNode snapshot) {
        JsonNode range = snapshot.path("time_range");
        if (range.isMissingNode() || range.isNull()) return null;
        return range.path("start").asString("") + ".." + range.path("end").asString("");
    }
}
