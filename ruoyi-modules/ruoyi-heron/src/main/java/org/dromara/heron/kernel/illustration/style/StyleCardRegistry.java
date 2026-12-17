package org.dromara.heron.kernel.illustration.style;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.kernel.illustration.StyleCard;
import org.dromara.heron.kernel.illustration.StyleCard.GateThresholds;
import org.dromara.heron.kernel.illustration.StyleCard.LabelRules;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 插画风格卡注册表：启动期扫描 {@code classpath*:ammo/article/illustration/styles/*}{@code /card.json}。
 *
 * <p>每张卡要求 {@code card.json} 的 id 等于目录名、id 不重复、{@code labels} 与
 * {@code thresholds} 存在且合法；不满足即抛 {@link IllegalStateException}，不静默跳过。
 * {@code styleDna} 从同目录 {@code style.md} 读取并填充（card.json 自带非空值时保留）。</p>
 */
@Component
public class StyleCardRegistry {

    private static final String DEFAULT_PATTERN = "classpath*:ammo/article/illustration/styles/*/card.json";
    private static final String STYLE_FILE = "style.md";
    private static final String CARD_FILE = "card.json";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Map<String, StyleCard> cardsById;

    /** Spring 装配入口：扫描 classpath 下的默认风格卡目录。 */
    @Autowired
    public StyleCardRegistry() {
        this(DEFAULT_PATTERN);
    }

    /**
     * 按资源模式扫描并校验风格卡；单测可传入测试资源模式。
     *
     * @param cardPattern Spring 资源 Ant 模式，例如 {@code classpath*:ammo/article/illustration/styles/{id}/card.json}
     * @throws IllegalStateException 未找到卡、卡解析失败、id 与目录不符或配置非法
     */
    public StyleCardRegistry(String cardPattern) {
        this.cardsById = index(scan(cardPattern));
    }

    /**
     * 直接用风格卡列表构造并校验，便于单测或外部装配。
     *
     * @param cards 风格卡列表，不能为 null
     * @throws IllegalStateException 卡字段缺失、阈值/标注规则非法或 id 重复
     */
    public StyleCardRegistry(List<StyleCard> cards) {
        this.cardsById = index(cards);
    }

    /**
     * 取一张已登记的卡。
     *
     * @param id 风格卡 id
     * @return 风格卡，不为 null
     * @throws HeronBusinessException 400 {@code article_image_input}：未登记
     */
    public StyleCard require(String id) {
        StyleCard card = cardsById.get(id);
        if (card == null) {
            throw new HeronBusinessException(400, "article_image_input", "未登记的插画风格卡：" + id);
        }
        return card;
    }

    /**
     * 全部已登记的风格卡，顺序与扫描/传入顺序一致。
     *
     * @return 不可变风格卡列表
     */
    public List<StyleCard> all() {
        return List.copyOf(cardsById.values());
    }

    /**
     * 全部已登记的风格卡 id。
     *
     * @return 不可变 id 集合
     */
    public Set<String> ids() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(cardsById.keySet()));
    }

    private static Map<String, StyleCard> index(List<StyleCard> cards) {
        if (cards == null) {
            throw new IllegalStateException("插画风格卡列表不能为 null");
        }
        Map<String, StyleCard> indexed = new LinkedHashMap<>();
        for (StyleCard card : cards) {
            if (card == null) {
                throw new IllegalStateException("插画风格卡不能为 null");
            }
            validateCard(card, "card id=" + card.id());
            if (indexed.putIfAbsent(card.id(), card) != null) {
                throw new IllegalStateException("插画风格卡 id 重复：" + card.id());
            }
        }
        return indexed;
    }

    private static List<StyleCard> scan(String cardPattern) {
        if (cardPattern == null || cardPattern.isBlank()) {
            throw new IllegalArgumentException("插画风格卡资源模式不能为空");
        }
        PathMatchingResourcePatternResolver resolver =
            new PathMatchingResourcePatternResolver(StyleCardRegistry.class.getClassLoader());
        Resource[] resources;
        try {
            resources = resolver.getResources(cardPattern);
        } catch (IOException e) {
            throw new IllegalStateException("插画风格卡扫描失败：" + cardPattern, e);
        }
        if (resources.length == 0) {
            throw new IllegalStateException("未找到插画风格卡：" + cardPattern);
        }
        List<Resource> ordered = new ArrayList<>(List.of(resources));
        ordered.sort(Comparator.comparing(StyleCardRegistry::urlOf));
        List<StyleCard> cards = new ArrayList<>();
        for (Resource cardResource : ordered) {
            String url = urlOf(cardResource);
            if (!url.endsWith("/" + CARD_FILE)) {
                throw new IllegalStateException("插画风格卡资源路径非法：" + url);
            }
            String base = url.substring(0, url.length() - ("/" + CARD_FILE).length());
            String dirName = base.substring(base.lastIndexOf('/') + 1);
            StyleCard parsed = parseCard(readUtf8(cardResource, url), url, dirName);
            Resource styleResource;
            try {
                styleResource = cardResource.createRelative(STYLE_FILE);
            } catch (IOException e) {
                throw new IllegalStateException("插画风格卡 style.md 路径解析失败：" + url, e);
            }
            if (!styleResource.exists()) {
                throw new IllegalStateException("插画风格卡缺少同目录 " + STYLE_FILE + "：" + url);
            }
            String styleDna = readUtf8(styleResource, url + " -> " + STYLE_FILE).strip();
            if (styleDna.isEmpty()) {
                throw new IllegalStateException("插画风格卡 " + STYLE_FILE + " 为空：" + url);
            }
            if (parsed.styleDna() == null || parsed.styleDna().isBlank()) {
                parsed = new StyleCard(parsed.id(), parsed.version(), parsed.name(), styleDna,
                    parsed.promptFragments(), parsed.thresholds(), parsed.labels());
            }
            cards.add(parsed);
        }
        return cards;
    }

    private static StyleCard parseCard(String text, String where, String dirName) {
        JsonNode root;
        try {
            root = JSON.readTree(text);
        } catch (JacksonException e) {
            throw new IllegalStateException("插画风格卡 JSON 无法解析：" + where, e);
        }
        if (root == null || !root.isObject()) {
            throw new IllegalStateException("插画风格卡 JSON 必须是对象：" + where);
        }
        String id = requiredText(root, "id", where);
        if (!id.equals(dirName)) {
            throw new IllegalStateException("插画风格卡 id 与目录不一致：" + where
                + "（id=" + id + "，目录=" + dirName + "）");
        }
        String version = requiredText(root, "version", where);
        String name = requiredText(root, "name", where);
        String styleDna = root.hasNonNull("styleDna") ? root.get("styleDna").asString("").strip() : "";

        Map<String, String> fragments = parseFragments(root, where);
        GateThresholds thresholds = parseThresholds(root, where);
        LabelRules labels = parseLabels(root, where);
        return new StyleCard(id, version, name, styleDna, fragments, thresholds, labels);
    }

    private static Map<String, String> parseFragments(JsonNode root, String where) {
        JsonNode node = root.get("promptFragments");
        if (node == null || node.isNull()) {
            throw new IllegalStateException("插画风格卡缺少 promptFragments：" + where);
        }
        if (!node.isObject()) {
            throw new IllegalStateException("插画风格卡 promptFragments 必须是对象：" + where);
        }
        Map<String, String> fragments = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : node.properties()) {
            JsonNode value = entry.getValue();
            if (!value.isString() || value.asString().isBlank()) {
                throw new IllegalStateException("插画风格卡 promptFragments 字段 " + entry.getKey()
                    + " 必须是非空字符串：" + where);
            }
            fragments.put(entry.getKey(), value.asString());
        }
        if (!fragments.containsKey("default")) {
            throw new IllegalStateException("插画风格卡 promptFragments 缺少 default 片段：" + where);
        }
        return fragments;
    }

    private static GateThresholds parseThresholds(JsonNode root, String where) {
        JsonNode node = root.get("thresholds");
        if (node == null || node.isNull()) {
            throw new IllegalStateException("插画风格卡缺少 thresholds：" + where);
        }
        if (!node.isObject()) {
            throw new IllegalStateException("插画风格卡 thresholds 必须是对象：" + where);
        }
        return new GateThresholds(
            requiredDouble(node, "minWhiteRatio", where),
            requiredDouble(node, "maxWhiteRatio", where),
            requiredDouble(node, "minInkRatio", where),
            requiredDouble(node, "maxInkRatio", where),
            requiredDouble(node, "maxColorRatio", where),
            requiredDouble(node, "maxTitleInkDensity", where));
    }

    private static LabelRules parseLabels(JsonNode root, String where) {
        JsonNode node = root.get("labels");
        if (node == null || node.isNull()) {
            throw new IllegalStateException("插画风格卡缺少 labels：" + where);
        }
        if (!node.isObject()) {
            throw new IllegalStateException("插画风格卡 labels 必须是对象：" + where);
        }
        return new LabelRules(
            requiredInt(node, "maxLabels", where),
            requiredInt(node, "maxCharsPerLabel", where));
    }

    private static void validateCard(StyleCard card, String where) {
        if (card.id() == null || card.id().isBlank()) {
            throw new IllegalStateException("插画风格卡缺少 id：" + where);
        }
        if (card.version() == null || card.version().isBlank()) {
            throw new IllegalStateException("插画风格卡缺少 version：" + where);
        }
        if (card.name() == null || card.name().isBlank()) {
            throw new IllegalStateException("插画风格卡缺少 name：" + where);
        }
        if (card.promptFragments() == null || card.promptFragments().isEmpty()) {
            throw new IllegalStateException("插画风格卡缺少 promptFragments：" + where);
        }
        for (Map.Entry<String, String> entry : card.promptFragments().entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank()
                || entry.getValue() == null || entry.getValue().isBlank()) {
                throw new IllegalStateException("插画风格卡 promptFragments 存在空键或空片段：" + where);
            }
        }
        if (!card.promptFragments().containsKey("default")) {
            throw new IllegalStateException("插画风格卡 promptFragments 缺少 default 片段：" + where);
        }
        validateThresholds(card.thresholds(), where);
        validateLabels(card.labels(), where);
    }

    private static void validateThresholds(GateThresholds thresholds, String where) {
        if (thresholds == null) {
            throw new IllegalStateException("插画风格卡缺少 thresholds：" + where);
        }
        double[] values = {
            thresholds.minWhiteRatio(), thresholds.maxWhiteRatio(),
            thresholds.minInkRatio(), thresholds.maxInkRatio(),
            thresholds.maxColorRatio(), thresholds.maxTitleInkDensity()
        };
        for (double value : values) {
            if (!Double.isFinite(value)) {
                throw new IllegalStateException("插画风格卡 thresholds 含非有限数值：" + where);
            }
        }
        if (thresholds.minWhiteRatio() <= 0 || thresholds.maxWhiteRatio() > 1
            || thresholds.minWhiteRatio() > thresholds.maxWhiteRatio()) {
            throw new IllegalStateException("插画风格卡 thresholds 白底率区间非法：" + where);
        }
        if (thresholds.minInkRatio() <= 0 || thresholds.maxInkRatio() > 1
            || thresholds.minInkRatio() > thresholds.maxInkRatio()) {
            throw new IllegalStateException("插画风格卡 thresholds 墨迹率区间非法：" + where);
        }
        if (thresholds.maxColorRatio() <= 0 || thresholds.maxColorRatio() > 1) {
            throw new IllegalStateException("插画风格卡 thresholds.maxColorRatio 必须在 (0, 1]：" + where);
        }
        if (thresholds.maxTitleInkDensity() <= 0 || thresholds.maxTitleInkDensity() > 1) {
            throw new IllegalStateException("插画风格卡 thresholds.maxTitleInkDensity 必须在 (0, 1]：" + where);
        }
    }

    private static void validateLabels(LabelRules labels, String where) {
        if (labels == null) {
            throw new IllegalStateException("插画风格卡缺少 labels：" + where);
        }
        if (labels.maxLabels() <= 0) {
            throw new IllegalStateException("插画风格卡 labels.maxLabels 必须 > 0：" + where);
        }
        if (labels.maxCharsPerLabel() <= 0) {
            throw new IllegalStateException("插画风格卡 labels.maxCharsPerLabel 必须 > 0：" + where);
        }
    }

    private static String requiredText(JsonNode node, String field, String where) {
        JsonNode value = node.get(field);
        if (value == null || !value.isString() || value.asString().isBlank()) {
            throw new IllegalStateException("插画风格卡缺少字段 " + field + "：" + where);
        }
        return value.asString();
    }

    private static double requiredDouble(JsonNode node, String field, String where) {
        JsonNode value = node.get(field);
        if (value == null || !value.isNumber()) {
            throw new IllegalStateException("插画风格卡 thresholds 缺少字段 " + field + "：" + where);
        }
        double result = value.asDouble();
        if (!Double.isFinite(result)) {
            throw new IllegalStateException("插画风格卡 thresholds 字段 " + field + " 非法：" + where);
        }
        return result;
    }

    private static int requiredInt(JsonNode node, String field, String where) {
        JsonNode value = node.get(field);
        if (value == null || !value.isIntegralNumber() || !value.isInt()) {
            throw new IllegalStateException("插画风格卡 labels 缺少字段 " + field + "：" + where);
        }
        return value.asInt();
    }

    private static String readUtf8(Resource resource, String where) {
        try (InputStream input = resource.getInputStream()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("插画风格卡资源不可读：" + where, e);
        }
    }

    private static String urlOf(Resource resource) {
        try {
            return resource.getURL().toString();
        } catch (IOException e) {
            throw new IllegalStateException("插画风格卡资源不可读：" + resource.getDescription(), e);
        }
    }
}
