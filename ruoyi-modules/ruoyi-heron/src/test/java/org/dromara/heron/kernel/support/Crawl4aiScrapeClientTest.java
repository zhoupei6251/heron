package org.dromara.heron.kernel.support;

import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class Crawl4aiScrapeClientTest {

    @Test
    void parseSuccessUnifiedWrapper() {
        String json = """
            {"tool":"scrape","data":{"ok":true,"markdown":"# 标题\\n正文一句","url":"https://ithome.com/1/1.htm"}}
            """;
        NewsArticleBody body = Crawl4aiScrapeClient.parseSuccess("https://ithome.com/1/1.htm", json, 12_000);
        assertTrue(body.html().contains("id=\"heron-crawl4ai-body\""));
        assertTrue(body.html().contains("正文一句"));
        assertEquals("https://ithome.com/1/1.htm", body.url());
        assertFalse(body.htmlSha256().isBlank());
    }

    @Test
    void parseSuccessLegacyShape() {
        String json = """
            {"ok":true,"markdown":"段落","url":"https://x.com/a"}
            """;
        NewsArticleBody body = Crawl4aiScrapeClient.parseSuccess("https://x.com/a", json, 12_000);
        assertTrue(body.html().contains("段落"));
    }

    @Test
    void parseFailureWhenMarkdownEmpty() {
        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> Crawl4aiScrapeClient.parseSuccess("https://x.com", "{\"tool\":\"scrape\",\"data\":{\"ok\":true}}", 12_000));
        assertEquals("crawl4ai_empty", ex.getCode());
    }
}
