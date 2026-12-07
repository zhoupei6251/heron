package org.dromara.heron.content.article;

import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.content.research.ArticleResearchPackage;
import org.dromara.heron.content.research.ResearchRef;
import org.dromara.heron.content.research.SourceType;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class ArticleAutoContentResearchPackageTest {

    private static final LocalDateTime FIXED = LocalDateTime.of(2026, 12, 7, 1, 2, 3);

    private final OpenAiModelClient llm = mock(OpenAiModelClient.class);
    private final ArticleImageSources images = mock(ArticleImageSources.class);
    private final ArticleAutoContent content = new ArticleAutoContent(llm, images);

    private static ArticleResearchPackage datasetPackage() {
        ArticleResearchPackage.DataEntry data = new ArticleResearchPackage.DataEntry(
            "sina-gold-xau", "2026-12-07T00:00:00Z", "daily", "USD/oz", "xau_usd", "digest-1",
            "limit=30", "{}");
        return ArticleResearchPackage.dataset(ResearchRef.dataset("sina-gold-xau", "daily"),
            "黄金周报", data, List.of(), FIXED);
    }

    private static ArticleResearchPackage trendPackage() {
        ArticleResearchPackage.TrendEntry trend = new ArticleResearchPackage.TrendEntry(
            "sina-gold-xau", "2026-11-20..2026-11-29", 10, "range", "xau_usd", "USD/oz", "{}");
        return ArticleResearchPackage.trend(ResearchRef.trend("sina-gold-xau", "window"),
            "金价趋势", trend, List.of(), FIXED);
    }

    private static ArticleResearchPackage knowledgePackage() {
        ArticleResearchPackage.KnowledgeEntry entry = new ArticleResearchPackage.KnowledgeEntry(
            "e1", "abc123", "https://example.org/e1", "条目", "说人话正文", false);
        return ArticleResearchPackage.knowledge(
            ResearchRef.knowledgePack("writing-book", "abc123", List.of("e1")),
            "知识条目", List.of(entry), List.of(), FIXED);
    }

    @Test
    void nonNewsSourcesAreRejectedBeforeCallingModel() {
        HeronBusinessException dataset = assertThrows(HeronBusinessException.class,
            () -> content.generate("题", datasetPackage(), "article", "pexels"));
        assertEquals("article_auto_source_unsupported:dataset", dataset.getCode());

        HeronBusinessException trend = assertThrows(HeronBusinessException.class,
            () -> content.generate("题", trendPackage(), "article", "pexels"));
        assertEquals("article_auto_source_unsupported:trend", trend.getCode());

        HeronBusinessException knowledge = assertThrows(HeronBusinessException.class,
            () -> content.generate("题", knowledgePackage(), "article", "pexels"));
        assertEquals("article_auto_source_unsupported:knowledge_pack", knowledge.getCode());

        verify(llm, never()).chatWithoutUsage(anyString(), anyString(), anyString());
    }

    @Test
    void newsPackageWithoutReadableBodyIsRejected() {
        ArticleResearchPackage pkg = ArticleResearchPackage.news(
            ResearchRef.news("item-1", "https://example.com/a"), "题", null,
            ArticleResearchPackage.BODY_FAILED, null, null, List.of(), FIXED);

        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> content.generate("题", pkg, "article", "pexels"));
        assertEquals("article_auto_body_unreadable", error.getCode());
        verify(llm, never()).chatWithoutUsage(anyString(), anyString(), anyString());
    }

    @Test
    void legacyBodyAdaptsToReadableNewsPackage() {
        NewsArticleBody body = new NewsArticleBody("https://example.com/a", FIXED,
            "<p>正文</p>", "sha-legacy");
        ArticleResearchPackage pkg = ArticleResearchPackage.fromNewsLegacy(body, "item-1", 2, 100.0);
        assertEquals(SourceType.NEWS, pkg.sourceType());
        assertTrue(pkg.newsBodyReadable());
        assertEquals("sha-legacy", pkg.evidence().get(0).body());
    }
}
