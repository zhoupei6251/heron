package org.dromara.heron.article.strategy;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.dromara.heron.domain.HeronBusinessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 图文题材策略定义：题材不是固定模板，而是给策划/写作提供编辑目标、读者、叙事、证据、配图与禁区。
 *
 * <p>定义放在资源 {@code prompt/toutiao-article/topic-strategies.json}，可持久化到 Run 输入并供 UI 查看。
 */
public record ArticleTopicStrategy(String id, String label, String editorialGoal, String reader, String angle,
                                   String narrative, String evidence, String images,
                                   List<String> qualityDimensions, List<String> applicableFormats,
                                   List<String> forbidden, List<String> keywords, List<String> sourceTypes) {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String RESOURCE = "/prompt/toutiao-article/topic-strategies.json";
    private static final List<ArticleTopicStrategy> ALL = load();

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

    /** 人工指定优先；未指定时按标题/意图关键词与来源类型做可解释的确定性路由。 */
    public static Selection resolve(String requested, String title, String intent, String sourceType) {
        if (requested != null && !requested.isBlank()) {
            return new Selection(require(requested).id(), "explicit");
        }
        return new Selection(autoSelect(title, intent, sourceType), "auto");
    }

    /** 按关键词命中数和来源类型打分；同分取定义顺序靠前者。 */
    public static String autoSelect(String title, String intent, String sourceType) {
        String text = ((title == null ? "" : title) + " " + (intent == null ? "" : intent)).toLowerCase(Locale.ROOT);
        String normalizedSource = sourceType == null ? "" : sourceType.strip().toLowerCase(Locale.ROOT);
        ArticleTopicStrategy best = null;
        int bestScore = -1;
        for (ArticleTopicStrategy strategy : ALL) {
            int score = 0;
            if (!normalizedSource.isEmpty() && strategy.sourceTypes().contains(normalizedSource)) score += 1;
            for (String keyword : strategy.keywords()) {
                if (!keyword.isBlank() && text.contains(keyword.toLowerCase(Locale.ROOT))) score += 2;
            }
            if (score > bestScore) {
                best = strategy;
                bestScore = score;
            }
        }
        return best == null ? "EXPLAINER" : best.id();
    }

    public record Selection(String topicId, String topicSource) { }

    private static List<ArticleTopicStrategy> load() {
        try (InputStream stream = ArticleTopicStrategy.class.getResourceAsStream(RESOURCE)) {
            if (stream == null) throw new IllegalStateException("缺少图文题材策略资源：" + RESOURCE);
            JsonNode root = JSON.readTree(stream);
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
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("图文题材策略不可读：" + RESOURCE, e);
        }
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
