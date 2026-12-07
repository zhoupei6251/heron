package org.dromara.heron.content.research;

import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ArticleResearchPackageTest {

    private static final LocalDateTime FIXED = LocalDateTime.of(2026, 12, 7, 1, 2, 3);

    private static ArticleResearchPackage newsPackage(String bodyHtml, Double heat, Integer rank) {
        ResearchRef ref = ResearchRef.news("item-1", "https://example.com/a");
        List<EvidenceItem> evidence = List.of(
            new EvidenceItem("url", "https://example.com/a", "正文链接", "sha-1", null));
        return ArticleResearchPackage.news(ref, "标题", bodyHtml,
            ArticleResearchPackage.BODY_FETCHED, heat, rank, evidence, FIXED);
    }

    @Test
    void sameContentProducesSameHash() {
        ArticleResearchPackage first = newsPackage("<p>正文</p>", 99.0, 3);
        ArticleResearchPackage second = newsPackage("<p>正文</p>", 99.0, 3);
        assertEquals(first.contentHash(), second.contentHash());
    }

    @Test
    void changingAnyFieldChangesHash() {
        ArticleResearchPackage base = newsPackage("<p>正文</p>", 99.0, 3);
        assertNotEquals(base.contentHash(), newsPackage("<p>另一段正文</p>", 99.0, 3).contentHash());
        assertNotEquals(base.contentHash(), newsPackage("<p>正文</p>", 100.0, 3).contentHash());
        assertNotEquals(base.contentHash(), newsPackage("<p>正文</p>", 99.0, 4).contentHash());

        ResearchRef ref = ResearchRef.news("item-2", "https://example.com/b");
        ArticleResearchPackage otherRef = ArticleResearchPackage.news(ref, "标题", "<p>正文</p>",
            ArticleResearchPackage.BODY_FETCHED, 99.0, 3, List.of(), FIXED);
        assertNotEquals(base.contentHash(), otherRef.contentHash());
    }

    @Test
    void listsAreCopiedAndImmutable() {
        List<EvidenceItem> evidence = new ArrayList<>();
        evidence.add(new EvidenceItem("url", "https://example.com/a", "正文链接", "sha-1", null));
        ArticleResearchPackage pkg = ArticleResearchPackage.news(
            ResearchRef.news("item-1", "https://example.com/a"), "标题", "<p>x</p>",
            ArticleResearchPackage.BODY_FETCHED, null, null, evidence, FIXED);
        evidence.add(new EvidenceItem("item", "item-2", "后来加的", null, null));
        assertEquals(1, pkg.evidence().size());
        assertThrows(UnsupportedOperationException.class, () -> pkg.evidence().add(
            new EvidenceItem("item", "x", "y", null, null)));
    }

    @Test
    void nonNewsSourceCannotCarryHeatRankOrBodyHtml() {
        ResearchRef dataset = ResearchRef.dataset("sina-gold-xau", "daily");
        ArticleResearchPackage.DataEntry data = new ArticleResearchPackage.DataEntry(
            "sina-gold-xau", "2026-12-07T00:00:00Z", "daily", "USD/oz", "xau_usd", "digest",
            "limit=30", "{}");
        HeronBusinessException heat = assertThrows(HeronBusinessException.class, () ->
            new ArticleResearchPackage(SourceType.DATASET, dataset, "标题", null,
                ArticleResearchPackage.BODY_UNKNOWN, 12.0, null, data, null, List.of(), List.of(), FIXED, null));
        assertTrue(heat.getCode().startsWith("research_package_heat_reserved"));

        HeronBusinessException body = assertThrows(HeronBusinessException.class, () ->
            new ArticleResearchPackage(SourceType.DATASET, dataset, "标题", "<p>不该有正文</p>",
                ArticleResearchPackage.BODY_UNKNOWN, null, null, data, null, List.of(), List.of(), FIXED, null));
        assertTrue(body.getCode().startsWith("research_package_body_reserved"));
    }

    @Test
    void legacyNewsBodyAdaptsToPackage() {
        NewsArticleBody body = new NewsArticleBody("https://example.com/a", FIXED, "<p>正文</p>", "sha-legacy");
        ArticleResearchPackage pkg = ArticleResearchPackage.fromNewsLegacy(body, "item-1", 2, 100.0);
        assertEquals(SourceType.NEWS, pkg.sourceType());
        assertEquals("<p>正文</p>", pkg.bodyHtml());
        assertEquals(100.0, pkg.heat());
        assertEquals(2, pkg.rank());
        assertTrue(pkg.newsBodyReadable());
        assertEquals("sha-legacy", pkg.evidence().get(0).body());
        assertEquals("item-1", pkg.ref().sourceItemId());
    }

    @Test
    void datasetPackageKeepsEntryAndOmitsHeatRank() {
        ResearchRef ref = ResearchRef.dataset("sina-gold-xau", "daily");
        ArticleResearchPackage.DataEntry data = new ArticleResearchPackage.DataEntry(
            "sina-gold-xau", "2026-12-07T00:00:00Z", "daily", "USD/oz", "xau_usd", "digest-1",
            "limit=30", "{\"rows\":[]}");
        ArticleResearchPackage pkg = ArticleResearchPackage.dataset(ref, "黄金周报", data, List.of(), FIXED);
        assertEquals(SourceType.DATASET, pkg.sourceType());
        assertNull(pkg.heat());
        assertNull(pkg.rank());
        assertNull(pkg.bodyHtml());
        assertEquals("digest-1", pkg.data().digest());
        assertEquals("limit=30", pkg.data().queryCondition());
    }
}
