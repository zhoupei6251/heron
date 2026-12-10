package org.dromara.heron.content.source;

import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.kernel.support.Crawl4aiScrapeClient;
import org.dromara.heron.kernel.support.FirecrawlScrapeClient;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ArticleResearchBodyFetcherTest {

    private static final URI URL = URI.create("https://example.com/a");
    private static final LocalDateTime FIXED = LocalDateTime.of(2026, 12, 9, 1, 0);
    private static final String LONG_TEXT = "正文".repeat(200);

    private final NewsSourceFetcher direct = mock(NewsSourceFetcher.class);
    private final FirecrawlScrapeClient firecrawl = mock(FirecrawlScrapeClient.class);
    private final Crawl4aiScrapeClient crawl4ai = mock(Crawl4aiScrapeClient.class);
    private final ArticleResearchBodyFetcher fetcher =
        new ArticleResearchBodyFetcher(direct, firecrawl, crawl4ai);

    private static NewsArticleBody body(String html) {
        return new NewsArticleBody("https://example.com/a", FIXED, html, "sha-" + html.hashCode());
    }

    @Test
    void readableDirectBodyNeverCallsManagedScrapers() {
        when(direct.fetchArticle(any(), eq(true), eq(60_000))).thenReturn(body("<p>" + LONG_TEXT + "</p>"));

        NewsArticleBody result = fetcher.fetchReadable(URL, "p", 60_000);

        assertEquals("sha-" + ("<p>" + LONG_TEXT + "</p>").hashCode(), result.htmlSha256());
        verifyNoInteractions(firecrawl, crawl4ai);
    }

    @Test
    void directFailureSkipsManagedScrapersWhenNoKeysConfigured() {
        HeronBusinessException failure = new HeronBusinessException(502, "news_source_unreachable", "不可达");
        when(direct.fetchArticle(any(), eq(true), eq(60_000))).thenThrow(failure);
        when(firecrawl.configured()).thenReturn(false);
        when(crawl4ai.configured()).thenReturn(false);

        HeronBusinessException thrown = assertThrows(HeronBusinessException.class,
            () -> fetcher.fetchReadable(URL, "p", 60_000));

        assertEquals("news_source_unreachable", thrown.getCode());
        verify(firecrawl, never()).scrapeArticle(any(), anyInt());
        verify(crawl4ai, never()).scrapeArticle(any(), anyInt());
    }

    @Test
    void unreadableDirectBodyUsesFirecrawlOnDemand() {
        when(direct.fetchArticle(any(), eq(true), eq(60_000))).thenReturn(body("<nav>菜单</nav>"));
        when(firecrawl.configured()).thenReturn(true);
        when(firecrawl.scrapeArticle(any(), eq(60_000)))
            .thenReturn(body("<article id=\"heron-firecrawl-body\"><pre>" + LONG_TEXT + "</pre></article>"));
        when(crawl4ai.configured()).thenReturn(true);

        NewsArticleBody result = fetcher.fetchReadable(URL, "p", 60_000);

        assertTrue(result.html().contains("heron-firecrawl-body"));
        verify(firecrawl).scrapeArticle(any(), eq(60_000));
        verifyNoInteractions(crawl4ai);
    }

    @Test
    void firecrawlFailureFallsThroughToCrawl4ai() {
        when(direct.fetchArticle(any(), eq(true), eq(60_000))).thenReturn(body("<nav>菜单</nav>"));
        when(firecrawl.configured()).thenReturn(true);
        when(firecrawl.scrapeArticle(any(), eq(60_000)))
            .thenThrow(new HeronBusinessException(502, "firecrawl_http_status", "HTTP 500"));
        when(crawl4ai.configured()).thenReturn(true);
        when(crawl4ai.scrapeArticle(any(), eq(60_000)))
            .thenReturn(body("<article id=\"heron-crawl4ai-body\"><pre>" + LONG_TEXT + "</pre></article>"));

        NewsArticleBody result = fetcher.fetchReadable(URL, "p", 60_000);

        assertTrue(result.html().contains("heron-crawl4ai-body"));
        verify(crawl4ai).scrapeArticle(any(), eq(60_000));
    }

    @Test
    void firecrawlFailureKeepsOriginalDirectFailureWhenNoCrawl4ai() {
        HeronBusinessException failure = new HeronBusinessException(502, "news_source_unreachable", "不可达");
        when(direct.fetchArticle(any(), eq(true), eq(60_000))).thenThrow(failure);
        when(firecrawl.configured()).thenReturn(true);
        when(firecrawl.scrapeArticle(any(), anyInt()))
            .thenThrow(new HeronBusinessException(502, "firecrawl_http_status", "HTTP 500"));
        when(crawl4ai.configured()).thenReturn(false);

        HeronBusinessException thrown = assertThrows(HeronBusinessException.class,
            () -> fetcher.fetchReadable(URL, "p", 60_000));

        assertEquals("news_source_unreachable", thrown.getCode());
    }
}
