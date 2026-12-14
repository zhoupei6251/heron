package org.dromara.heron.kernel.support;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.config.properties.HeronFirecrawlProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Firecrawl Cloud {@code /v2/scrape}：单页主内容 Markdown，供图文取证对照或可选替代直连抓取。
 */
@Slf4j
@Service
public class FirecrawlScrapeClient {

    /** Firecrawl 兜底正文的 Jsoup 选择器；后续抽取统一用它，站点原选择器不适用。 */
    public static final String BODY_SELECTOR = "#heron-firecrawl-body";
    private static final URI SCRAPE_URI = URI.create("https://api.firecrawl.dev/v2/scrape");
    private static final Duration TIMEOUT = Duration.ofSeconds(120);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HeronFirecrawlProperties properties;
    private final HttpClient http;

    @org.springframework.beans.factory.annotation.Autowired
    public FirecrawlScrapeClient(HeronFirecrawlProperties properties) {
        this(properties, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build());
    }

    FirecrawlScrapeClient(HeronFirecrawlProperties properties, HttpClient http) {
        this.properties = properties;
        this.http = http;
    }

    /** 配了 Key 就可用；是否调用由调用方按需决定，不再另设开关。 */
    public boolean configured() {
        return properties.getApiKey() != null && !properties.getApiKey().isBlank();
    }

    /**
     * 调用 Firecrawl 并把 Markdown 包成与 {@link org.dromara.heron.article.pipeline.ArticleAutoContent#source} 兼容的 HTML。
     */
    public NewsArticleBody scrapeArticle(URI url, int maxCodePoints) {
        if (!configured()) {
            throw new HeronBusinessException(503, "firecrawl_not_configured", "Firecrawl 未配置或未启用");
        }
        if (maxCodePoints < 4_000 || maxCodePoints > 120_000) {
            throw new IllegalArgumentException("正文前缀长度必须在 4000–120000 之间");
        }
        String pageUrl = url.toString();
        String requestBody = JSON.createObjectNode()
            .put("url", pageUrl)
            .put("onlyMainContent", true)
            .set("formats", JSON.createArrayNode().add("markdown"))
            .toString();
        HttpRequest request = HttpRequest.newBuilder(SCRAPE_URI)
            .timeout(TIMEOUT)
            .header("Authorization", "Bearer " + properties.getApiKey().strip())
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
            .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new HeronBusinessException(502, "firecrawl_unreachable", "Firecrawl 请求被中断");
        } catch (java.io.IOException e) {
            log.warn("Firecrawl 无法访问 url={} reason={}", pageUrl, e.getMessage());
            throw new HeronBusinessException(502, "firecrawl_unreachable", "Firecrawl 无法访问: " + e.getMessage());
        }
        if (response.statusCode() >= 400) {
            log.warn("Firecrawl HTTP 错误 url={} status={}", pageUrl, response.statusCode());
            throw new HeronBusinessException(502, "firecrawl_http_status",
                "Firecrawl HTTP " + response.statusCode());
        }
        return parseSuccess(pageUrl, response.body(), maxCodePoints);
    }

    static NewsArticleBody parseSuccess(String requestedUrl, String responseJson, int maxCodePoints) {
        JsonNode root;
        try {
            root = JSON.readTree(responseJson);
        } catch (Exception e) {
            throw new HeronBusinessException(502, "firecrawl_schema", "Firecrawl 响应不可解析");
        }
        if (!root.path("success").asBoolean(false)) {
            String error = root.path("error").asString("unknown");
            throw new HeronBusinessException(502, "firecrawl_api_error", "Firecrawl 抓取失败: " + error);
        }
        JsonNode data = root.path("data");
        String markdown = data.path("markdown").asString("").strip();
        if (markdown.isBlank()) {
            throw new HeronBusinessException(409, "firecrawl_empty", "Firecrawl 未返回正文 Markdown");
        }
        int end = markdown.length() <= maxCodePoints ? markdown.length()
            : markdown.offsetByCodePoints(0, maxCodePoints);
        String clipped = markdown.substring(0, end);
        String canonical = data.path("metadata").path("sourceURL").asString(requestedUrl);
        if (canonical.isBlank()) {
            canonical = requestedUrl;
        }
        String html = wrapMarkdown(clipped);
        byte[] full = html.getBytes(StandardCharsets.UTF_8);
        return new NewsArticleBody(canonical, LocalDateTime.now(ZoneOffset.UTC), html, DigestUtil.sha256Hex(full));
    }

    static String wrapMarkdown(String markdown) {
        return "<article id=\"heron-firecrawl-body\" data-heron-fetch=\"firecrawl\"><pre>"
            + HtmlUtils.htmlEscape(markdown) + "</pre></article>";
    }
}
