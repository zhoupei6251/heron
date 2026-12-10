package org.dromara.heron.kernel.support;

import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FirecrawlScrapeClientTest {

    @Test
    void parseSuccessWrapsMarkdownForSelector() {
        String json = """
            {"success":true,"data":{"markdown":"# 标题\\n正文一句","metadata":{"sourceURL":"https://ithome.com/1/1.htm"}}}
            """;
        NewsArticleBody body = FirecrawlScrapeClient.parseSuccess("https://ithome.com/1/1.htm", json, 12_000);
        assertTrue(body.html().contains("id=\"heron-firecrawl-body\""));
        assertTrue(body.html().contains("正文一句"));
        assertEquals("https://ithome.com/1/1.htm", body.url());
        assertFalse(body.htmlSha256().isBlank());
    }

    @Test
    void parseFailureWhenMarkdownEmpty() {
        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> FirecrawlScrapeClient.parseSuccess("https://x.com", "{\"success\":true,\"data\":{}}", 12_000));
        assertEquals("firecrawl_empty", ex.getCode());
    }
}
