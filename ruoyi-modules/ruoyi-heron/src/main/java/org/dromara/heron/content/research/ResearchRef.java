package org.dromara.heron.content.research;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 冻结进 Run 输入与快照决策的最小不可变来源引用。
 *
 * <p>引用只携带身份、定位与版本/窗口，不携带正文或数据条目；适配器按引用选择，
 * 重试与续做都读同一份冻结引用，不会两次跑到不同来源上。定位字段按来源类型择一：
 * <ul>
 *   <li>{@link SourceType#NEWS}：sourceItemId + url；</li>
 *   <li>{@link SourceType#DATASET}：datasetId（数据源 source_key）+ windowKey；</li>
 *   <li>{@link SourceType#TREND}：datasetId（趋势所依据的数据集）+ windowKey；</li>
 *   <li>{@link SourceType#KNOWLEDGE_PACK}：packageId（知识源 key）+ version（锁定 commit）。</li>
 * </ul>
 */
public record ResearchRef(String sourceType, String sourceItemId, String url, String datasetId,
                          String packageId, String version, String windowKey,
                          Map<String, String> attributes) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public ResearchRef {
        sourceType = SourceType.normalize(sourceType);
        sourceItemId = blankToNull(sourceItemId);
        url = blankToNull(url);
        datasetId = blankToNull(datasetId);
        packageId = blankToNull(packageId);
        version = blankToNull(version);
        windowKey = blankToNull(windowKey);
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }

    /** 新闻引用：条目身份 + 可追溯正文链接。 */
    public static ResearchRef news(String sourceItemId, String url) {
        return new ResearchRef(SourceType.NEWS, sourceItemId, url, null, null, null, null, Map.of());
    }

    /** 数据集引用：source_key + 请求窗口（点数/节奏）。 */
    public static ResearchRef dataset(String datasetId, String windowKey) {
        return new ResearchRef(SourceType.DATASET, null, null, datasetId, null, null, windowKey, Map.of());
    }

    /** 趋势引用：所依据的数据集 source_key + 比较窗口。 */
    public static ResearchRef trend(String datasetId, String windowKey) {
        return new ResearchRef(SourceType.TREND, null, null, datasetId, null, null, windowKey, Map.of());
    }

    /** 知识包引用：包 key + 锁定版本；条目 ID 走 attributes.entryIds。 */
    public static ResearchRef knowledgePack(String packageId, String version, List<String> entryIds) {
        Map<String, String> attrs = new LinkedHashMap<>();
        if (entryIds != null && !entryIds.isEmpty()) {
            attrs.put("entryIds", String.join(",", entryIds));
        }
        return new ResearchRef(SourceType.KNOWLEDGE_PACK, null, null, null, packageId, version, null, attrs);
    }

    /** 来源身份键：同一类型 + 同一定位只出现一条来源行；幂等写入按它查重。 */
    public String identityKey() {
        String locator = firstNonBlank(sourceItemId, datasetId, packageId, url);
        return sourceType + "|" + (locator == null ? "" : locator);
    }

    /** 知识条目 ID 列表；其他来源返回空列表。 */
    public List<String> entryIds() {
        String raw = attributes.get("entryIds");
        if (raw == null || raw.isBlank()) return List.of();
        return List.of(raw.split(","));
    }

    /** 序列化为可冻结进 Run 输入/快照决策的 JSON 对象。 */
    public JsonNode toJson() {
        var node = JSON.createObjectNode();
        node.put("sourceType", sourceType);
        putIfPresent(node, "sourceItemId", sourceItemId);
        putIfPresent(node, "url", url);
        putIfPresent(node, "datasetId", datasetId);
        putIfPresent(node, "packageId", packageId);
        putIfPresent(node, "version", version);
        putIfPresent(node, "windowKey", windowKey);
        if (!attributes.isEmpty()) {
            var attrs = node.putObject("attributes");
            attributes.forEach(attrs::put);
        }
        return node;
    }

    /** 从阶段输入 JSON 解析冻结引用；历史输入缺 sourceType 时按新闻兼容。 */
    public static ResearchRef fromInput(JsonNode input) {
        if (input == null) {
            throw new org.dromara.heron.domain.HeronBusinessException(400, "research_ref_input", "研究引用输入为空");
        }
        String sourceType = input.path("sourceType").asString(SourceType.NEWS);
        String datasetId = firstNonBlank(input.path("datasetId").asString(""),
            input.path("sourceKey").asString(""));
        String packageId = firstNonBlank(input.path("packageId").asString(""),
            input.path("knowledgeKey").asString(""));
        List<String> entryIds = new java.util.ArrayList<>();
        var entries = input.path("entryIds");
        if (entries.isArray()) {
            entries.forEach(item -> entryIds.add(item.asString()));
        } else if (entries.isTextual() && !entries.asString().isBlank()) {
            entryIds.addAll(List.of(entries.asString().split(",")));
        }
        Map<String, String> attrs = new LinkedHashMap<>();
        var attrNode = input.path("attributes");
        if (attrNode.isObject()) {
            attrNode.properties().forEach(entry -> attrs.put(entry.getKey(), entry.getValue().asString("")));
        }
        if (!entryIds.isEmpty()) {
            attrs.put("entryIds", String.join(",", entryIds));
        }
        return new ResearchRef(sourceType,
            firstNonBlank(input.path("sourceItemId").asString(""), input.path("sourceId").asString()),
            input.path("url").asString(""), datasetId, packageId,
            input.path("version").asString(""), input.path("windowKey").asString(""), attrs);
    }

    private static void putIfPresent(tools.jackson.databind.node.ObjectNode node, String key, String value) {
        if (value != null) node.put(key, value);
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) return value.strip();
        }
        return null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
