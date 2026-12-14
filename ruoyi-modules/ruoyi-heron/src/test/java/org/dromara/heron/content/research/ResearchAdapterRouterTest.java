package org.dromara.heron.content.research;

import org.dromara.heron.video.evidence.trend.TrendResearchAdapter;
import org.dromara.heron.video.evidence.knowledge.KnowledgePackResearchAdapter;
import org.dromara.heron.video.evidence.dataset.DatasetResearchAdapter;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.video.evidence.dataset.DatasetAdapter;
import org.dromara.heron.video.evidence.dataset.DatasetFetchService;
import org.dromara.heron.config.properties.HeronCrawl4aiProperties;
import org.dromara.heron.config.properties.HeronFirecrawlProperties;
import org.dromara.heron.content.source.ArticleResearchBodyFetcher;
import org.dromara.heron.content.source.NewsSourceFetcher;
import org.dromara.heron.kernel.support.Crawl4aiScrapeClient;
import org.dromara.heron.kernel.support.FirecrawlScrapeClient;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ResearchAdapterRouterTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final LocalDateTime FIXED = LocalDateTime.of(2026, 12, 7, 1, 2, 3);

    @TempDir
    Path temp;

    private final NewsSourceFetcher fetcher = mock(NewsSourceFetcher.class);
    private final DatasetFetchService datasetFetch = mock(DatasetFetchService.class);
    private final DatasetFetchService trendFetch = mock(DatasetFetchService.class);
    private ArticleResearchBodyFetcher researchBodies;
    private ResearchAdapterRouter router;

    @BeforeEach
    void setUp() throws Exception {
        Path dir = temp.resolve("writing-book");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("manifest.json"),
            "{\"title\":\"写作书\",\"originUrl\":\"https://example.org\",\"pinnedCommit\":\"abc123\","
                + "\"pinnedDate\":\"2026-12-01\",\"license\":\"CC BY 4.0\"}");
        Files.writeString(dir.resolve("entries.json"),
            "{\"entries\":[{\"entryId\":\"e1\",\"chapterTitle\":\"第一章\",\"title\":\"标题条目\","
                + "\"plain\":\"正文\",\"benefit\":\"b\",\"cost\":\"c\",\"evidenceLevel\":\"standard\","
                + "\"sourceText\":\"摘录\",\"sourceUrls\":[\"https://example.org/e1\"]}]}");
        Files.writeString(dir.resolve("LICENSE"), "CC BY 4.0");

        HeronProductionProperties props = new HeronProductionProperties();
        props.setKnowledgeRoot(temp);

        DatasetAdapter datasetAdapter = mock(DatasetAdapter.class);
        when(datasetFetch.adapterFor(ResearchTestFixtures.SOURCE_KEY)).thenReturn(datasetAdapter);
        when(datasetFetch.snapshot(ResearchTestFixtures.SOURCE_KEY, 30))
            .thenReturn(ResearchTestFixtures.risingDataset());
        when(trendFetch.adapterFor(ResearchTestFixtures.SOURCE_KEY)).thenReturn(datasetAdapter);
        when(trendFetch.snapshot(ResearchTestFixtures.SOURCE_KEY, 30))
            .thenReturn(ResearchTestFixtures.risingDataset());
        when(fetcher.fetchArticle(any(), anyBoolean(), anyInt()))
            .thenReturn(new NewsArticleBody("https://example.com/a", FIXED,
                "<p>" + "正文".repeat(200) + "</p>", "sha-1"));
        HeronFirecrawlProperties firecrawlProps = new HeronFirecrawlProperties();
        researchBodies = new ArticleResearchBodyFetcher(fetcher,
            new FirecrawlScrapeClient(firecrawlProps), new Crawl4aiScrapeClient(new HeronCrawl4aiProperties()));

        router = new ResearchAdapterRouter(List.of(
            new NewsResearchAdapter(researchBodies),
            new DatasetResearchAdapter(datasetFetch),
            new TrendResearchAdapter(trendFetch),
            new KnowledgePackResearchAdapter(props)));
    }

    @Test
    void newsRoutesToHtmlFetchAdapter() {
        ObjectNode input = JSON.createObjectNode();
        input.put("selector", "p");
        ResearchOutcome outcome = router.resolve(
            ResearchRef.news("item-1", "https://example.com/a"), input);
        assertEquals(SourceType.NEWS, outcome.pkg().sourceType());
        verify(fetcher, times(1)).fetchArticle(any(), eq(true), eq(60_000));
    }

    @Test
    void datasetTrendKnowledgeDoNotCallHtmlFetcher() {
        router.resolve(ResearchRef.dataset(ResearchTestFixtures.SOURCE_KEY, "daily"), JSON.createObjectNode());
        router.resolve(ResearchRef.trend(ResearchTestFixtures.SOURCE_KEY, "window"), JSON.createObjectNode());
        router.resolve(ResearchRef.knowledgePack("writing-book", "abc123", List.of("e1")),
            JSON.createObjectNode());

        // 非新闻来源零 HTML 抓取：只断言新闻那次调用，其余来源不得触发 fetcher。
        verify(fetcher, never()).fetchArticle(any(), anyBoolean(), anyInt());
    }

    @Test
    void unregisteredSourceTypeIsRejectedWithStableCode() {
        ResearchAdapterRouter partial = new ResearchAdapterRouter(List.of(
            new NewsResearchAdapter(researchBodies), new DatasetResearchAdapter(datasetFetch)));

        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> partial.resolve(ResearchRef.trend(ResearchTestFixtures.SOURCE_KEY, "window"),
                JSON.createObjectNode()));
        assertEquals("research_source_unsupported:trend", error.getCode());
    }
}
