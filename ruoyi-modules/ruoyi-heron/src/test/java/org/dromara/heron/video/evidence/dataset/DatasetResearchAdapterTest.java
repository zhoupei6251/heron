package org.dromara.heron.video.evidence.dataset;

import org.dromara.heron.content.research.SourceType;
import org.dromara.heron.content.research.SignalDraft;
import org.dromara.heron.content.research.ResearchTestFixtures;
import org.dromara.heron.content.research.ResearchRef;
import org.dromara.heron.content.research.ResearchOutcome;
import org.dromara.heron.content.research.ArticleResearchPackage;
import org.dromara.heron.video.evidence.dataset.DatasetAdapter;
import org.dromara.heron.video.evidence.dataset.DatasetFetchService;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DatasetResearchAdapterTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final DatasetFetchService fetchService = mock(DatasetFetchService.class);
    private final DatasetResearchAdapter adapter = new DatasetResearchAdapter(fetchService);

    @Test
    void keepsDatasetFieldsAndOmitsHeatRank() {
        DatasetAdapter datasetAdapter = mock(DatasetAdapter.class);
        when(fetchService.adapterFor(ResearchTestFixtures.SOURCE_KEY)).thenReturn(datasetAdapter);
        when(fetchService.snapshot(ResearchTestFixtures.SOURCE_KEY, 30))
            .thenReturn(ResearchTestFixtures.risingDataset());

        ResearchOutcome outcome = adapter.resolve(
            ResearchRef.dataset(ResearchTestFixtures.SOURCE_KEY, "daily"), JSON.createObjectNode());
        ArticleResearchPackage pkg = outcome.pkg();

        assertEquals(SourceType.DATASET, pkg.sourceType());
        ArticleResearchPackage.DataEntry data = pkg.data();
        assertEquals(ResearchTestFixtures.SOURCE_KEY, data.datasetId());
        assertEquals("2026-12-07T00:00:00Z", data.dataTime());
        assertEquals("daily", data.windowKey());
        assertEquals(ResearchTestFixtures.UNIT, data.unit());
        assertEquals(ResearchTestFixtures.METRIC_KEY, data.metricKey());
        assertEquals(ResearchTestFixtures.DIGEST, data.digest());
        assertEquals("limit=30", data.queryCondition());
        assertNotNull(data.snapshotJson());

        // 数据集不伪造热度/榜序，也不带新闻正文 HTML。
        assertNull(pkg.heat());
        assertNull(pkg.rank());
        assertNull(pkg.bodyHtml());

        SignalDraft signal = outcome.signals().get(0);
        assertEquals("DATA", signal.signalType());
        assertNull(signal.rawValue());
        assertEquals(ResearchTestFixtures.METRIC_KEY, signal.metricKey());
        assertEquals(ResearchTestFixtures.UNIT, signal.unit());
    }

    @Test
    void unsupportedWhenAdapterMissing() {
        when(fetchService.adapterFor("no-adapter")).thenReturn(null);

        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> adapter.resolve(ResearchRef.dataset("no-adapter", "daily"), JSON.createObjectNode()));
        assertEquals("research_source_unsupported:dataset", error.getCode());
    }

    @Test
    void unsupportedWhenFetchCapabilityAbsent() {
        DatasetResearchAdapter empty = new DatasetResearchAdapter(null);

        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> empty.resolve(ResearchRef.dataset(ResearchTestFixtures.SOURCE_KEY, "daily"),
                JSON.createObjectNode()));
        assertEquals("research_source_unsupported:dataset", error.getCode());
    }
}
