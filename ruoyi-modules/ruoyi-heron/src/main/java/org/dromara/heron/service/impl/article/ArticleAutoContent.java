package org.dromara.heron.service.impl.article;

import lombok.RequiredArgsConstructor;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.service.contract.NewsArticleBody;
import org.dromara.heron.service.contract.ToutiaoArticleContract;
import org.dromara.heron.service.impl.shared.support.ModelJson;
import org.dromara.heron.service.impl.shared.support.OpenAiModelClient;
import org.jsoup.Jsoup;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 从已取证的公开正文生产头条可读稿；与 Vibe 口播写稿分离，独立提示词与审核闸。 */
@Service
@RequiredArgsConstructor
class ArticleAutoContent {
    static final String MODEL = "deepseek/deepseek-v4.1-flash";
    private static final Set<String> TOPICS = Set.of("technology", "life", "knowledge");
    private static final int MIN_PARAGRAPHS = 4;
    private static final int MAX_PARAGRAPHS = 6;
    private static final int IMAGE_PARAGRAPHS = 3;
    private static final int LEAD_MAX = 160;
    private static final int OFFER_LIMIT = 8;
    private static final Pattern DIGITS = Pattern.compile("\\d+[\\d.%年月日天]*");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String DRAFT_SYSTEM = resource("/prompt/toutiao-article/writing-style.md")
        + "\n\n---\n\n" + resource("/prompt/toutiao-article/draft-contract.md");
    private static final String REVIEW_SYSTEM = resource("/prompt/toutiao-article/editorial-review.md");
    private final OpenAiModelClient llm;
    private final ArticleImageSources images;

    /** 无完整正文、审核不通过或配图无法核验时退稿。 */
    Result generate(String title, NewsArticleBody evidence, String bodySelector, String provider) {
        if (!MODEL.equals(llm.modelName())) throw denied("article_auto_model", "自动图文须使用批准的写作模型");
        String source = Jsoup.parse(evidence.html()).select(bodySelector).text().strip();
        if (source.length() < 350) throw denied("article_auto_source_short", "正文取证闸：原页缺乏可用正文，不能按热榜摘要写作");
        source = source.substring(0, Math.min(14000, source.length()));
        JsonNode draft = call(DRAFT_SYSTEM, JSON.writeValueAsString(Map.of("topic", title, "body", source)));
        rejectDraftShape(draft);
        var offers = buildOffers(draft, provider);
        JsonNode review = call(REVIEW_SYSTEM, JSON.writeValueAsString(Map.of(
            "source", source, "draft", draft, "offers", offersPayload(offers))));
        return materialize(draft, review, source, offers, provider);
    }

    private void rejectDraftShape(JsonNode draft) {
        if ("reject".equals(draft.path("category").asString(""))) {
            throw denied("article_auto_topic", "选题闸：题材不适合自动图文白名单");
        }
        if (!TOPICS.contains(draft.path("category").asString(""))) {
            throw denied("article_auto_topic", "选题或写稿闸：题材不在自动白名单");
        }
        var paragraphs = draft.path("paragraphs");
        if (!paragraphs.isArray() || paragraphs.size() < MIN_PARAGRAPHS || paragraphs.size() > MAX_PARAGRAPHS) {
            throw denied("article_auto_topic", "选题或写稿闸：段落数应为 " + MIN_PARAGRAPHS + "–" + MAX_PARAGRAPHS);
        }
        int imageQueries = 0;
        for (int i = 0; i < paragraphs.size(); i++) {
            String text = paragraphs.get(i).path("text").asString("").strip();
            if (text.isEmpty()) throw denied("article_auto_contract", "成稿结构闸：第 " + (i + 1) + " 段不能为空");
            if (i == 0 && text.codePointCount(0, text.length()) > LEAD_MAX) {
                throw denied("article_auto_contract", "成稿结构闸：首段超过 " + LEAD_MAX + " 字");
            }
            if (paragraphs.get(i).has("image_query")) {
                imageQueries++;
                String query = paragraphs.get(i).path("image_query").asString("").strip().toLowerCase();
                if (!query.matches("[a-z0-9][a-z0-9 -]{2,79}")) {
                    throw denied("article_auto_image_query", "配图闸：第 " + (i + 1) + " 段的图库检索词不合规");
                }
            }
        }
        if (imageQueries != IMAGE_PARAGRAPHS) {
            throw denied("article_auto_contract", "成稿结构闸：需要恰好 " + IMAGE_PARAGRAPHS + " 段配图检索词");
        }
    }

    private Map<Integer, List<ArticleImageSources.Candidate>> buildOffers(JsonNode draft, String provider) {
        var offers = new LinkedHashMap<Integer, List<ArticleImageSources.Candidate>>();
        var paragraphs = draft.path("paragraphs");
        for (int i = 0; i < paragraphs.size(); i++) {
            JsonNode part = paragraphs.get(i);
            if (!part.has("image_query")) continue;
            int paragraph = i + 1;
            String query = part.path("image_query").asString("").strip().toLowerCase();
            var found = images.search(provider, query).stream().limit(OFFER_LIMIT).toList();
            if (found.isEmpty()) throw denied("article_auto_image_missing", "配图闸：第 " + paragraph + " 段没有可用候选图");
            offers.put(paragraph, found);
        }
        return offers;
    }

    private static List<Map<String, String>> offersPayload(Map<Integer, List<ArticleImageSources.Candidate>> offers) {
        var payload = new ArrayList<Map<String, String>>();
        offers.forEach((paragraph, list) -> {
            for (int i = 0; i < list.size(); i++) {
                var item = list.get(i);
                payload.add(Map.of(
                    "paragraph", Integer.toString(paragraph),
                    "option", Integer.toString(i + 1),
                    "title", item.title(),
                    "provider", item.provider(),
                    "id", item.id()));
            }
        });
        return payload;
    }

    private Result materialize(JsonNode draft, JsonNode review, String source,
                               Map<Integer, List<ArticleImageSources.Candidate>> offers, String provider) {
        if (!review.path("pass").isBoolean()) {
            throw denied("article_auto_review_rejected", "内容审核闸：模型返回无法解析");
        }
        if (!review.path("pass").asBoolean()) {
            String part = label(review.path("part").asString("content"));
            String reason = review.path("reason").asString("rejected");
            throw denied("article_auto_review_rejected", "内容审核闸：" + part + "未通过（" + reason + "）");
        }
        String titleQuote = review.path("title_quote").asString("").strip();
        if (titleQuote.length() < 20 || titleQuote.length() > 240 || !source.contains(titleQuote)) {
            throw denied("article_auto_review_rejected", "内容审核闸：标题证据无法在原文中定位");
        }
        var quotes = review.path("paragraph_quotes");
        var paragraphs = draft.path("paragraphs");
        if (!quotes.isArray() || quotes.size() != paragraphs.size()) {
            throw denied("article_auto_review_rejected", "内容审核闸：段落证据数量不匹配");
        }
        for (int i = 0; i < paragraphs.size(); i++) {
            String quote = quotes.get(i).asString("").strip();
            String text = paragraphs.get(i).path("text").asString("");
            if (quote.length() < 20 || quote.length() > 240 || !source.contains(quote)) {
                throw denied("article_auto_review_rejected", "内容审核闸：第 " + (i + 1) + " 段证据无法在原文中定位");
            }
            var numbers = DIGITS.matcher(text);
            while (numbers.find()) {
                String token = numbers.group();
                if (!quote.contains(token) && !titleQuote.contains(token)) {
                    throw denied("article_auto_review_rejected", "内容审核闸：第 " + (i + 1) + " 段数字或日期缺少原文支持");
                }
            }
        }
        int coverParagraph = review.path("cover_paragraph").asInt(0);
        var picks = new LinkedHashMap<String, ArticleBundleService.Selection>();
        var captions = new LinkedHashMap<Integer, String>();
        var used = new java.util.HashSet<String>();
        for (var chosen : review.path("images")) {
            int paragraph = chosen.path("paragraph").asInt(0);
            int option = chosen.path("option").asInt(0);
            String caption = chosen.path("caption").asString("").strip();
            var slot = offers.get(paragraph);
            if (slot == null || option < 1 || option > slot.size() || caption.isEmpty() || caption.length() > 100) {
                throw denied("article_auto_image_review", "配图闸：第 " + paragraph + " 段选图或图注不合规");
            }
            var candidate = slot.get(option - 1);
            if (!used.add(candidate.provider() + ":" + candidate.id())) {
                throw denied("article_auto_image_duplicate", "配图闸：重复使用同一张图");
            }
            picks.put(Integer.toString(paragraph), new ArticleBundleService.Selection(provider, candidate.id()));
            captions.put(paragraph, caption);
        }
        if (picks.size() != IMAGE_PARAGRAPHS || !picks.containsKey(Integer.toString(coverParagraph))) {
            throw denied("article_auto_image_review", "配图闸：封面段或图片数量不符合契约");
        }
        var article = JSON.createObjectNode().put("title", draft.path("title").asString(""))
            .put("cover_asset_id", Integer.toString(coverParagraph));
        var output = article.putArray("paragraphs");
        for (int i = 0; i < paragraphs.size(); i++) {
            int paragraph = i + 1;
            var node = output.addObject().put("text", paragraphs.get(i).path("text").asString(""));
            if (captions.containsKey(paragraph)) {
                node.putObject("image").put("asset_id", Integer.toString(paragraph)).put("caption", captions.get(paragraph));
            }
        }
        List<String> violations = ToutiaoArticleContract.violations(article);
        if (!violations.isEmpty()) {
            throw denied("article_auto_contract", "成稿结构闸：" + String.join("；", violations.stream().limit(5).toList()));
        }
        return new Result(article, Map.copyOf(picks), titleQuote);
    }

    private static String label(String part) {
        return switch (part) {
            case "title" -> "标题";
            case "paragraph" -> "正文";
            case "image" -> "配图";
            default -> "内容";
        };
    }

    private JsonNode call(String system, String input) {
        String answer = llm.chatWithoutUsage(system, input, MODEL);
        if (answer == null || answer.length() > 32000) throw denied("article_auto_model_response", "模型返回空或超限");
        try {
            return JSON.readTree(ModelJson.unwrap(answer));
        } catch (JacksonException e) {
            throw denied("article_auto_model_response", "模型返回内容不是合法 JSON");
        }
    }

    private static HeronBusinessException denied(String code, String message) {
        return new HeronBusinessException(409, code, message);
    }

    private static String resource(String path) {
        try (InputStream stream = ArticleAutoContent.class.getResourceAsStream(path)) {
            if (stream == null) throw new IllegalStateException("缺少提示词资源 " + path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("提示词资源不可读 " + path, e);
        }
    }

    record Result(ObjectNode article, Map<String, ArticleBundleService.Selection> picks, String reviewQuote) { }
}
