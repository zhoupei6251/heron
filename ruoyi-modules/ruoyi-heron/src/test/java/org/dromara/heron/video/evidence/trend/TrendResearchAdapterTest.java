package org.dromara.heron.video.evidence.trend;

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

class TrendResearchAdapterTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final DatasetFetchService fetchService = mock(DatasetFetchService.class);
    private final TrendResearchAdapter adapter = new TrendResearchAdapter(fetchService);

    @Test
    void keepsSourceWindowSampleAndVerifiableDataWithoutHeat() {
        DatasetAdapter datasetAdapter = mock(DatasetAdapter.class);
        when(fetchService.adapterFor(ResearchTestFixtures.SOURCE_KEY)).thenReturn(datasetAdapter);
        when(fetchService.snapshot(ResearchTestFixtures.SOURCE_KEY, 30))
            .thenReturn(ResearchTestFixtures.risingDataset());

        ResearchOutcome outcome = adapter.resolve(
            ResearchRef.trend(ResearchTestFixtures.SOURCE_KEY, "2026-11-20..2026-11-29"),
            JSON.createObjectNode());
        ArticleResearchPackage pkg = outcome.pkg();

        assertEquals(SourceType.TREND, pkg.sourceType());
        ArticleResearchPackage.TrendEntry trend = pkg.trend();
        assertEquals(ResearchTestFixtures.SOURCE_KEY, trend.trendSource());
        assertEquals(10, trend.sampleCount());
        assertNotNull(trend.compareWindow());
        assertTrue(trend.compareWindow().contains(".."));
        assertNotNull(trend.verdict());
        assertTrue(trend.verifiableJson().contains("trend/1"));
        assertEquals(ResearchTestFixtures.METRIC_KEY, trend.metricKey());
        assertEquals(ResearchTestFixtures.UNIT, trend.unit());

        // 趋势可信度不是新闻热度：不填 heat/rank，信号也不带 rawValue。
        assertNull(pkg.heat());
        assertNull(pkg.rank());
        assertNull(pkg.bodyHtml());
        SignalDraft signal = outcome.signals().get(0);
        assertEquals("TREND", signal.signalType());
        assertNull(signal.rawValue());
    }

    @Test
    void unsupportedWhenAdapterMissing() {
        when(fetchService.adapterFor("no-adapter")).thenReturn(null);

        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> adapter.resolve(ResearchRef.trend("no-adapter", "window"), JSON.createObjectNode()));
        assertEquals("research_source_unsupported:trend", error.getCode());
    }

    @Test
    void unsupportedWhenFetchCapabilityAbsent() {
        TrendResearchAdapter empty = new TrendResearchAdapter(null);

        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> empty.resolve(ResearchRef.trend(ResearchTestFixtures.SOURCE_KEY, "window"),
                JSON.createObjectNode()));
        assertEquals("research_source_unsupported:trend", error.getCode());
    }
}
