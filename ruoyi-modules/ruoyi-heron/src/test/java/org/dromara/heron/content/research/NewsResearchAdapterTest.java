package org.dromara.heron.content.research;

import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.content.source.ArticleResearchBodyFetcher;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class NewsResearchAdapterTest {

    private static final LocalDateTime FIXED = LocalDateTime.of(2026, 12, 7, 1, 2, 3);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ArticleResearchBodyFetcher fetcher = mock(ArticleResearchBodyFetcher.class);
    private final NewsResearchAdapter adapter = new NewsResearchAdapter(fetcher);

    @Test
    void retainsItemUrlStatusRankHeatAndEvidence() {
        NewsArticleBody body = new NewsArticleBody("https://example.com/a", FIXED, "<p>正文</p>", "sha-1");
        when(fetcher.fetchReadable(any(URI.class), any(), eq(60_000))).thenReturn(body);

        ObjectNode input = JSON.createObjectNode();
        input.put("title", "标题");
        input.put("summary", "摘要");
        input.put("heat", 12000);
        input.put("rankNo", 3);
        input.put("selector", "article");

        ResearchOutcome outcome = adapter.resolve(ResearchRef.news("item-1", "https://example.com/a"), input);
        ArticleResearchPackage pkg = outcome.pkg();

        assertEquals(SourceType.NEWS, pkg.sourceType());
        assertEquals("<p>正文</p>", pkg.bodyHtml());
        assertEquals(ArticleResearchPackage.BODY_FETCHED, pkg.bodyStatus());
        assertEquals(12000.0, pkg.heat());
        assertEquals(3, pkg.rank());
        assertEquals("https://example.com/a", outcome.source().url());
        assertEquals(3, outcome.source().rankNo());
        assertEquals("item-1", outcome.source().sourceItemId());

        EvidenceItem urlEvidence = pkg.evidence().get(0);
        assertEquals("url", urlEvidence.kind());
        assertEquals("sha-1", urlEvidence.body());
        assertEquals("article", urlEvidence.position());

        assertEquals(2, outcome.signals().size());
        SignalDraft heat = outcome.signals().get(0);
        assertEquals("HEAT", heat.signalType());
        assertEquals(0, BigDecimal.valueOf(12000).compareTo(heat.rawValue()));
        SignalDraft rank = outcome.signals().get(1);
        assertEquals("RANK", rank.signalType());
        assertEquals(0, BigDecimal.valueOf(3).compareTo(rank.rawValue()));
    }

    @Test
    void expectedSourceHashRejectsChangedPageForShadowComparison() {
        when(fetcher.fetchReadable(any(URI.class), any(), anyInt()))
            .thenReturn(new NewsArticleBody("https://example.com/a", FIXED, "<p>正文</p>", "sha-new"));
        ObjectNode input = JSON.createObjectNode();
        input.put("expectedSourceSha256", "a".repeat(64));

        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> adapter.resolve(ResearchRef.news("item-3", "https://example.com/a"), input));

        assertEquals("article_v3_shadow_source_changed", ex.getCode());
    }

    @Test
    void blankBodyMarkedFailedWithoutFabricatingHeat() {
        when(fetcher.fetchReadable(any(URI.class), any(), anyInt()))
            .thenReturn(new NewsArticleBody("https://example.com/a", FIXED, "", "sha-2"));

        ResearchOutcome outcome = adapter.resolve(
            ResearchRef.news("item-2", "https://example.com/a"), JSON.createObjectNode());

        assertEquals(ArticleResearchPackage.BODY_FAILED, outcome.pkg().bodyStatus());
        assertNull(outcome.pkg().heat());
        assertTrue(outcome.signals().isEmpty());
    }
}
