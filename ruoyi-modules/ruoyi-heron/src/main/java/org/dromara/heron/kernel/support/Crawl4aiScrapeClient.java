package org.dromara.heron.kernel.support;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.config.properties.HeronCrawl4aiProperties;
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
 * Crawl4AI Cloud {@code /tools/scrape}：单页 Markdown，在 Firecrawl 之后按需替补。
 */
@Slf4j
@Service
public class Crawl4aiScrapeClient {

    /** Crawl4AI 兜底正文的 Jsoup 选择器。 */
    public static final String BODY_SELECTOR = "#heron-crawl4ai-body";
    private static final URI SCRAPE_URI = URI.create("https://api.crawl4ai.com/tools/scrape");
    private static final Duration TIMEOUT = Duration.ofSeconds(120);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HeronCrawl4aiProperties properties;
    private final HttpClient http;

    @org.springframework.beans.factory.annotation.Autowired
    public Crawl4aiScrapeClient(HeronCrawl4aiProperties properties) {
        this(properties, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build());
    }

    Crawl4aiScrapeClient(HeronCrawl4aiProperties properties, HttpClient http) {
        this.properties = properties;
        this.http = http;
    }

    public boolean configured() {
        return properties.getApiKey() != null && !properties.getApiKey().isBlank();
    }

    public NewsArticleBody scrapeArticle(URI url, int maxCodePoints) {
        if (!configured()) {
            throw new HeronBusinessException(503, "crawl4ai_not_configured", "Crawl4AI 未配置");
        }
        if (maxCodePoints < 4_000 || maxCodePoints > 120_000) {
            throw new IllegalArgumentException("正文前缀长度必须在 4000–120000 之间");
        }
        String pageUrl = url.toString();
        String requestBody = JSON.createObjectNode()
            .put("url", pageUrl)
            .put("format", "md")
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
            throw new HeronBusinessException(502, "crawl4ai_unreachable", "Crawl4AI 请求被中断");
        } catch (java.io.IOException e) {
            log.warn("Crawl4AI 无法访问 url={} reason={}", pageUrl, e.getMessage());
            throw new HeronBusinessException(502, "crawl4ai_unreachable", "Crawl4AI 无法访问: " + e.getMessage());
        }
        if (response.statusCode() >= 400) {
            log.warn("Crawl4AI HTTP 错误 url={} status={}", pageUrl, response.statusCode());
            throw new HeronBusinessException(502, "crawl4ai_http_status",
                "Crawl4AI HTTP " + response.statusCode());
        }
        return parseSuccess(pageUrl, response.body(), maxCodePoints);
    }

    static NewsArticleBody parseSuccess(String requestedUrl, String responseJson, int maxCodePoints) {
        JsonNode root;
        try {
            root = JSON.readTree(responseJson);
        } catch (Exception e) {
            throw new HeronBusinessException(502, "crawl4ai_schema", "Crawl4AI 响应不可解析");
        }
        String markdown = extractMarkdown(root);
        if (markdown.isBlank()) {
            throw new HeronBusinessException(409, "crawl4ai_empty", "Crawl4AI 未返回正文 Markdown");
        }
        int end = markdown.length() <= maxCodePoints ? markdown.length()
            : markdown.offsetByCodePoints(0, maxCodePoints);
        String clipped = markdown.substring(0, end);
        String canonical = extractCanonicalUrl(root, requestedUrl);
        String html = wrapMarkdown(clipped);
        byte[] full = html.getBytes(StandardCharsets.UTF_8);
        return new NewsArticleBody(canonical, LocalDateTime.now(ZoneOffset.UTC), html, DigestUtil.sha256Hex(full));
    }

    static String extractMarkdown(JsonNode root) {
        JsonNode data = root.path("data");
        if (!data.isMissingNode()) {
            if (!data.path("ok").asBoolean(true)) {
                String err = data.path("error").asString(data.path("message").asString("unknown"));
                throw new HeronBusinessException(502, "crawl4ai_api_error", "Crawl4AI 抓取失败: " + err);
            }
            return data.path("markdown").asString("").strip();
        }
        if (!root.path("ok").asBoolean(false)) {
            String err = root.path("error").asString(root.path("message").asString("unknown"));
            throw new HeronBusinessException(502, "crawl4ai_api_error", "Crawl4AI 抓取失败: " + err);
        }
        return root.path("markdown").asString("").strip();
    }

    static String extractCanonicalUrl(JsonNode root, String requestedUrl) {
        JsonNode data = root.path("data");
        String fromData = data.path("url").asString(data.path("source_url").asString("")).strip();
        if (!fromData.isBlank()) {
            return fromData;
        }
        String fromRoot = root.path("url").asString("").strip();
        return fromRoot.isBlank() ? requestedUrl : fromRoot;
    }

    static String wrapMarkdown(String markdown) {
        return "<article id=\"heron-crawl4ai-body\" data-heron-fetch=\"crawl4ai\"><pre>"
            + HtmlUtils.htmlEscape(markdown) + "</pre></article>";
    }
}
