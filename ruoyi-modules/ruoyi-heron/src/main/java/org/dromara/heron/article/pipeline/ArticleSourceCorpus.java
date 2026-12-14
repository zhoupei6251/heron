package org.dromara.heron.article.pipeline;

import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.domain.HeronBusinessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 研究语料：一篇主来源 + 至多两篇独立补充来源，冻结成单一写作输入。
 *
 * <p>多来源不是为了凑长度：补充来源要带来新的可核验事实。写作与事实审核都消费同一份
 * 带来源标记的语料，引文可以定位到任一来源；默认没有补充来源时，语料就是主来源正文，
 * 与历史单来源行为逐字一致。
 *
 * <p>只记录状态与出处，不把“抓到三条转载”当成三份独立证据：独立来源数按发布方去重，
 * 失败/空正文的补充来源保留原因，供复盘而不是静默丢弃。
 */
record ArticleSourceCorpus(NewsArticleBody primary, String primaryText, List<Source> supplements,
                           String contentHash) {

    static final String SCHEMA = "heron-research-corpus/1";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_TEXT_CHARS = 12_000;

    /** 单条补充来源的冻结结果；status 只有 FETCHED/FAILED/SKIPPED 三种。 */
    record Source(String url, String publisher, String selector, String sha256, String artifactId,
                  String text, String status, String reason) {
        boolean fetched() {
            return "FETCHED".equals(status) && text != null && !text.isBlank();
        }
    }

    ArticleSourceCorpus {
        if (primary == null || primaryText == null || primaryText.isBlank()) {
            throw new HeronBusinessException(400, "article_corpus_primary", "研究语料缺少主来源正文");
        }
        supplements = supplements == null ? List.of() : List.copyOf(supplements);
        if (contentHash == null || contentHash.isBlank()) {
            contentHash = computeHash(primary.url(), primaryText, supplements);
        }
    }

    static ArticleSourceCorpus single(NewsArticleBody primary, String primaryText) {
        return new ArticleSourceCorpus(primary, primaryText, List.of(), null);
    }

    /** 写作输入：主来源在前，补充来源逐条标记出处；单来源时等于原文。 */
    String text() {
        if (supplements.stream().noneMatch(Source::fetched)) return primaryText;
        StringBuilder text = new StringBuilder(primaryText);
        int index = 2;
        for (Source source : supplements) {
            if (!source.fetched()) continue;
            text.append("\n\n【来源 ").append(index++).append("｜")
                .append(label(source)).append("】\n").append(source.text());
        }
        return text.toString();
    }

    /** 局部修订逐来源验证引文，不允许把两份正文接成一条证据。 */
    List<String> sourceTexts() {
        var texts = new ArrayList<String>();
        texts.add(primaryText);
        supplements.stream().filter(Source::fetched).map(Source::text).forEach(texts::add);
        return List.copyOf(texts);
    }

    /** 独立发布方数量：同一发布方的转载只算一份，不能虚增来源广度。 */
    int publisherCount() {
        List<String> publishers = new ArrayList<>();
        publishers.add(publisherOf(primary.url()));
        for (Source source : supplements) {
            if (source.fetched()) publishers.add(blank(source.publisher()) ? publisherOf(source.url()) : source.publisher());
        }
        return (int) publishers.stream().map(value -> value.toLowerCase(Locale.ROOT)).distinct().count();
    }

    int sourceCount() {
        return 1 + (int) supplements.stream().filter(Source::fetched).count();
    }

    ObjectNode toJson() {
        ObjectNode node = JSON.createObjectNode();
        node.put("schema", SCHEMA);
        node.put("contentHash", contentHash);
        ObjectNode head = node.putObject("primary");
        head.put("url", primary.url());
        head.put("sha256", primary.htmlSha256());
        head.put("chars", primaryText.length());
        head.put("text", primaryText);
        ArrayNode items = node.putArray("supplements");
        for (Source source : supplements) {
            ObjectNode item = items.addObject();
            item.put("url", source.url());
            item.put("publisher", nullToEmpty(source.publisher()));
            item.put("selector", nullToEmpty(source.selector()));
            item.put("sha256", nullToEmpty(source.sha256()));
            item.put("artifactId", source.artifactId() == null ? 0L : Long.parseLong(source.artifactId()));
            item.put("chars", source.fetched() ? source.text().length() : 0);
            item.put("status", source.status());
            item.put("reason", nullToEmpty(source.reason()));
            if (source.fetched()) item.put("text", source.text());
        }
        return node;
    }

    static ArticleSourceCorpus read(String json) {
        JsonNode node;
        try {
            node = JSON.readTree(json);
        } catch (RuntimeException e) {
            throw new HeronBusinessException(409, "article_corpus_invalid", "研究语料不是合法 JSON");
        }
        JsonNode head = node.path("primary");
        String url = head.path("url").asString("");
        String text = head.path("text").asString("");
        if (url.isBlank() || text.isBlank()) {
            throw new HeronBusinessException(409, "article_corpus_invalid", "研究语料缺少主来源正文");
        }
        NewsArticleBody primary = new NewsArticleBody(url, null, null, head.path("sha256").asString(""));
        List<Source> supplements = new ArrayList<>();
        for (JsonNode item : node.path("supplements")) {
            supplements.add(new Source(item.path("url").asString(""), item.path("publisher").asString(""),
                item.path("selector").asString(""), item.path("sha256").asString(""),
                String.valueOf(item.path("artifactId").asLong(0)), item.path("text").asString(""),
                item.path("status").asString("SKIPPED"), item.path("reason").asString("")));
        }
        return new ArticleSourceCorpus(primary, text, supplements, node.path("contentHash").asString(""));
    }

    private static String computeHash(String primaryUrl, String primaryText, List<Source> supplements) {
        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("schema", SCHEMA);
        canonical.put("primaryUrl", primaryUrl);
        canonical.put("primaryText", primaryText);
        canonical.put("supplements", supplements.stream().map(source -> Map.of(
            "url", nullToEmpty(source.url()), "status", nullToEmpty(source.status()),
            "sha256", nullToEmpty(source.sha256()), "text", nullToEmpty(source.text()))).toList());
        return DigestUtil.sha256Hex(JSON.writeValueAsString(canonical).getBytes(StandardCharsets.UTF_8));
    }

    private static String label(Source source) {
        String publisher = blank(source.publisher()) ? publisherOf(source.url()) : source.publisher();
        return publisher + "｜" + source.url();
    }

    private static String publisherOf(String url) {
        try {
            String host = URI.create(url).getHost();
            return host == null ? url : host;
        } catch (RuntimeException e) {
            return url;
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
