package org.dromara.heron.article.strategy;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.domain.HeronBusinessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 图文题材策略定义：题材不是固定模板，而是给策划/写作提供编辑目标、读者、叙事、证据、配图与禁区。
 *
 * <p>定义放在资源 {@code prompt/article/topic-strategies.json}，可持久化到 Run 输入并供 UI 查看。
 * 自动分类按关键词命中数与来源类型加分做可解释的确定性路由；无命中、同分与弱匹配都在
 * {@link Selection#reason()} 里写明，并给出 0-1 置信度，不把弱匹配包装成确定结论。
 */
public record ArticleTopicStrategy(String id, String label, String editorialGoal, String reader, String angle,
                                   String narrative, String evidence, String images,
                                   List<String> qualityDimensions, List<String> applicableFormats,
                                   List<String> forbidden, List<String> keywords, List<String> sourceTypes) {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String RESOURCE = "/prompt/article/topic-strategies.json";
    private static final JsonNode DEFINITION = loadDefinition();
    /** 策略集合版本；资源文件改了即变，进入 Run 冻结输入与阶段指纹。 */
    public static final String VERSION = DEFINITION.path("version").asString("article-topic-strategies/0");
    private static final List<ArticleTopicStrategy> ALL = parse(DEFINITION);

    /** 弱匹配/无命中的回退策略：不把任意新闻标题硬塞进热点新闻。 */
    static final String FALLBACK_NEWS = "EXPLAINER";
    static final String FALLBACK_DATASET = "DATA_STORY";
    static final String FALLBACK_KNOWLEDGE = "KNOWLEDGE";

    public ArticleTopicStrategy {
        qualityDimensions = qualityDimensions == null ? List.of() : List.copyOf(qualityDimensions);
        applicableFormats = applicableFormats == null ? List.of() : List.copyOf(applicableFormats);
        forbidden = forbidden == null ? List.of() : List.copyOf(forbidden);
        keywords = keywords == null ? List.of() : List.copyOf(keywords);
        sourceTypes = sourceTypes == null ? List.of() : List.copyOf(sourceTypes);
    }

    public static List<ArticleTopicStrategy> all() {
        return ALL;
    }

    public static ArticleTopicStrategy require(String id) {
        String normalized = id == null ? "" : id.strip().toUpperCase(Locale.ROOT);
        for (ArticleTopicStrategy strategy : ALL) {
            if (strategy.id().equals(normalized)) return strategy;
        }
        throw new HeronBusinessException(400, "article_topic_invalid", "未登记的图文题材：" + id);
    }

    /**
     * 人工指定优先；未指定时按标题/意图关键词与来源类型做可解释的确定性路由。
     *
     * @return 题材 id、来源（explicit/auto）、置信度与分类理由；人工指定置信度恒为 1
     */
    public static Selection resolve(String requested, String title, String intent, String sourceType) {
        if (requested != null && !requested.isBlank()) {
            String id = require(requested).id();
            return new Selection(id, "explicit", 1.0, "人工指定题材：" + id);
        }
        return classify(title, intent, sourceType);
    }

    /**
     * 按关键词命中数和来源类型打分；同分先看来源类型是否吻合，再按定义顺序靠前者。
     * 完全没有关键词命中时按来源类型回退：dataset/trend→DATA_STORY、knowledge_pack→KNOWLEDGE、
     * 其余（新闻等）→EXPLAINER，不再默默落到排第一的 HOT_NEWS。
     */
    public static String autoSelect(String title, String intent, String sourceType) {
        return classify(title, intent, sourceType).topicId();
    }

    public static Selection classify(String title, String intent, String sourceType) {
        String text = ((title == null ? "" : title) + " " + (intent == null ? "" : intent))
            .toLowerCase(Locale.ROOT);
        String source = sourceType == null ? "" : sourceType.strip().toLowerCase(Locale.ROOT);
        List<Scored> scored = new ArrayList<>();
        for (ArticleTopicStrategy strategy : ALL) {
            List<String> hits = new ArrayList<>();
            for (String keyword : strategy.keywords()) {
                String normalized = keyword.toLowerCase(Locale.ROOT);
                if (!normalized.isBlank() && text.contains(normalized)) hits.add(keyword);
            }
            boolean sourceMatch = !source.isEmpty() && strategy.sourceTypes().contains(source);
            // 来源类型加分只在有关键词命中时生效：否则任意新闻都会和第一个 news 策略打平。
            int score = hits.size() * 2 + (sourceMatch && !hits.isEmpty() ? 1 : 0);
            if (score > 0) scored.add(new Scored(strategy.id(), score, sourceMatch, List.copyOf(hits)));
        }
        if (scored.isEmpty()) {
            String fallback = fallbackFor(source);
            String reason = "无关键词命中，按来源类型回退：" + (source.isBlank() ? "未知" : source) + "→" + fallback;
            return new Selection(fallback, "auto", 0.35, reason);
        }
        scored.sort((a, b) -> {
            int byScore = Integer.compare(b.score(), a.score());
            if (byScore != 0) return byScore;
            int bySource = Boolean.compare(b.sourceMatch(), a.sourceMatch());
            if (bySource != 0) return bySource;
            int byHits = Integer.compare(b.hits().size(), a.hits().size());
            if (byHits != 0) return byHits;
            return Integer.compare(ALL.indexOf(require(a.id())), ALL.indexOf(require(b.id())));
        });
        Scored best = scored.getFirst();
        List<String> tied = scored.stream().filter(item -> item.score() == best.score())
            .map(Scored::id).toList();
        double confidence = 0.4 + 0.1 * Math.min(best.hits().size(), 3) + (best.sourceMatch() ? 0.15 : 0);
        if (tied.size() > 1) confidence -= 0.1;
        confidence = Math.round(Math.max(0.3, Math.min(0.95, confidence)) * 100) / 100.0;
        StringBuilder reason = new StringBuilder("关键词命中=").append(best.hits());
        if (best.sourceMatch()) reason.append("；来源类型加分=").append(source);
        if (tied.size() > 1) reason.append("；同分按来源/命中数/定义顺序取 ").append(best.id())
            .append("，候选=").append(tied);
        return new Selection(best.id(), "auto", confidence, reason.toString());
    }

    private record Scored(String id, int score, boolean sourceMatch, List<String> hits) { }

    /**
     * 题材策略推荐的首个可用格式档案；题材与格式绑定，不再让两种档案各自选一套结构。
     *
     * @param topicId   已冻结的题材 id
     * @param fallback  任何推荐格式都不可用时退回的档案 id
     */
    public static String preferredFormat(String topicId, String fallback) {
        if (topicId == null || topicId.isBlank()) return fallback;
        ArticleTopicStrategy strategy;
        try {
            strategy = require(topicId);
        } catch (HeronBusinessException e) {
            return fallback;
        }
        for (String candidate : strategy.applicableFormats()) {
            if (ArticleFormatProfile.isKnown(candidate)) return candidate;
        }
        return fallback;
    }

    private static String fallbackFor(String source) {
        return switch (source) {
            case "dataset", "trend" -> FALLBACK_DATASET;
            case "knowledge_pack" -> FALLBACK_KNOWLEDGE;
            default -> FALLBACK_NEWS;
        };
    }

    public record Selection(String topicId, String topicSource, double confidence, String reason) {
        /** 兼容只关心题材 id 与来源的调用方。 */
        public Selection(String topicId, String topicSource) {
            this(topicId, topicSource, "explicit".equals(topicSource) ? 1.0 : 0.0, "");
        }
    }

    private static JsonNode loadDefinition() {
        try (InputStream stream = ArticleTopicStrategy.class.getResourceAsStream(RESOURCE)) {
            if (stream == null) throw new IllegalStateException("缺少图文题材策略资源：" + RESOURCE);
            return JSON.readTree(stream);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("图文题材策略不可读：" + RESOURCE, e);
        }
    }

    private static List<ArticleTopicStrategy> parse(JsonNode root) {
        List<ArticleTopicStrategy> result = new ArrayList<>();
        for (JsonNode item : root.path("topics")) {
            result.add(new ArticleTopicStrategy(
                item.path("id").asString(""),
                item.path("label").asString(""),
                item.path("editorialGoal").asString(""),
                item.path("reader").asString(""),
                item.path("angle").asString(""),
                item.path("narrative").asString(""),
                item.path("evidence").asString(""),
                item.path("images").asString(""),
                texts(item.path("qualityDimensions")),
                texts(item.path("applicableFormats")),
                texts(item.path("forbidden")),
                texts(item.path("keywords")),
                texts(item.path("sourceTypes"))));
        }
        if (result.isEmpty()) throw new IllegalStateException("图文题材策略为空：" + RESOURCE);
        return List.copyOf(result);
    }

    private static List<String> texts(JsonNode array) {
        List<String> values = new ArrayList<>();
        if (array != null && array.isArray()) {
            for (JsonNode item : array) {
                if (item.isString() && !item.asString().isBlank()) values.add(item.asString().strip());
            }
        }
        return values;
    }
}
