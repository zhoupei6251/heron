package org.dromara.heron.intake.research;

import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.domain.HeronBusinessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 多来源研究简报：把语料整理成“被几个来源确认的事实、来源之间的冲突、新信息、背景、推断与缺口”。
 *
 * <p>只做研究结论的结构化，不生成文章；所有来源编号都指向本次冻结语料里的第 N 个来源。
 * 冲突必须至少两个来源各执一词；只有一个来源的说法只能进 confirmed 或 inferences。
 */
public record ArticleResearchBrief(List<Fact> confirmedFacts, List<Conflict> conflicts,
                                  List<String> newInformation, List<String> background,
                                  List<String> inferences, List<String> gaps, List<String> consensus,
                                  String contentHash) {

    /** 被多个来源共同支持的事实；sources 是 1 基来源编号。 */
    public record Fact(String fact, List<Integer> sources) { }

    /** 来源之间的冲突：topic 是争点，positions 至少两条，handling 是本篇准备怎么处理。 */
    public record Conflict(String topic, List<Position> positions, String handling) { }

    /** 单个来源在冲突里的说法。 */
    public record Position(int source, String claim) { }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_FACTS = 12;
    private static final int MAX_CONFLICTS = 6;
    private static final int MAX_LIST = 8;

    public ArticleResearchBrief {
        confirmedFacts = confirmedFacts == null ? List.of() : List.copyOf(confirmedFacts);
        conflicts = conflicts == null ? List.of() : List.copyOf(conflicts);
        newInformation = clean(newInformation);
        background = clean(background);
        inferences = clean(inferences);
        gaps = clean(gaps);
        // 同题共识是判断信息增量的基线：缺字段按空处理，旧存档与旧桩不必因此失败。
        consensus = clean(consensus);
        if (confirmedFacts.size() > MAX_FACTS || conflicts.size() > MAX_CONFLICTS) {
            throw invalid("研究简报事实或冲突数量超过上限");
        }
        contentHash = DigestUtil.sha256Hex(JSON.writeValueAsString(canonical(
            confirmedFacts, conflicts, newInformation, background, inferences, gaps, consensus)));
    }

    /** 从模型输出解析；sourceCount 用于拒绝指向不存在来源的编号。 */
    public static ArticleResearchBrief from(JsonNode node, int sourceCount) {
        if (node == null || !node.isObject()) throw invalid("研究简报必须是 JSON 对象");
        List<Fact> facts = new ArrayList<>();
        for (JsonNode item : array(node, "confirmed_facts")) {
            String fact = text(item, "fact", 8, 160);
            List<Integer> sources = sources(item.path("sources"), sourceCount);
            if (sources.isEmpty()) throw invalid("确认事实必须标注来源编号");
            facts.add(new Fact(fact, sources));
        }
        List<Conflict> conflicts = new ArrayList<>();
        for (JsonNode item : array(node, "conflicts")) {
            String topic = text(item, "topic", 4, 80);
            List<Position> positions = new ArrayList<>();
            for (JsonNode position : array(item, "positions")) {
                int source = position.path("source").asInt(0);
                if (source < 1 || source > sourceCount) throw invalid("冲突来源编号越界：" + source);
                positions.add(new Position(source, text(position, "claim", 6, 160)));
            }
            if (positions.size() < 2) throw invalid("冲突至少需要两个来源各执一词");
            conflicts.add(new Conflict(topic, List.copyOf(positions), text(item, "handling", 4, 200)));
        }
        return new ArticleResearchBrief(facts, conflicts, list(node, "new_information"),
            list(node, "background"), list(node, "inferences"), list(node, "gaps"),
            list(node, "consensus"), null);
    }

    /** 从已冻结产物回读；来源数用于重新校验编号。 */
    public static ArticleResearchBrief read(String json, int sourceCount) {
        if (json == null || json.isBlank()) throw invalid("研究简报为空");
        try {
            return from(JSON.readTree(json), sourceCount);
        } catch (HeronBusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            throw invalid("研究简报无法解析");
        }
    }

    public String toJson() {
        ObjectNode node = JSON.createObjectNode();
        ArrayNode facts = node.putArray("confirmed_facts");
        for (Fact fact : confirmedFacts) {
            ObjectNode item = facts.addObject().put("fact", fact.fact());
            ArrayNode sources = item.putArray("sources");
            fact.sources().forEach(sources::add);
        }
        ArrayNode conflictArray = node.putArray("conflicts");
        for (Conflict conflict : conflicts) {
            ObjectNode item = conflictArray.addObject().put("topic", conflict.topic());
            ArrayNode positions = item.putArray("positions");
            for (Position position : conflict.positions()) {
                positions.addObject().put("source", position.source()).put("claim", position.claim());
            }
            item.put("handling", conflict.handling());
        }
        putList(node, "new_information", newInformation);
        putList(node, "background", background);
        putList(node, "inferences", inferences);
        putList(node, "gaps", gaps);
        putList(node, "consensus", consensus);
        node.put("content_hash", contentHash);
        return node.toString();
    }

    /** 给策划提示词用的紧凑文本；不替代原语料，只提供研究结论。 */
    public String promptText() {
        StringBuilder out = new StringBuilder();
        appendFacts(out);
        for (Conflict conflict : conflicts) {
            out.append("- 冲突：").append(conflict.topic()).append("；");
            for (Position position : conflict.positions()) {
                out.append("来源").append(position.source()).append("：").append(position.claim()).append("；");
            }
            out.append("处理：").append(conflict.handling()).append('\n');
        }
        appendList(out, "新信息", newInformation);
        appendList(out, "背景", background);
        appendList(out, "推断（不得写成事实）", inferences);
        appendList(out, "缺口", gaps);
        appendList(out, "同题共识（判断信息增量的基线）", consensus);
        return out.toString().strip();
    }

    private void appendFacts(StringBuilder out) {
        if (confirmedFacts.isEmpty()) return;
        out.append("确认事实：\n");
        for (Fact fact : confirmedFacts) {
            out.append("- ").append(fact.fact()).append("（来源 ")
                .append(String.join("、", fact.sources().stream().map(String::valueOf).toList()))
                .append("）\n");
        }
    }

    private static void appendList(StringBuilder out, String label, List<String> values) {
        if (values.isEmpty()) return;
        out.append(label).append("：\n");
        for (String value : values) {
            out.append("- ").append(value).append('\n');
        }
    }

    private static ObjectNode canonical(List<Fact> facts, List<Conflict> conflicts, List<String> news,
                                        List<String> background, List<String> inferences, List<String> gaps,
                                        List<String> consensus) {
        ObjectNode node = JSON.createObjectNode();
        ArrayNode factArray = node.putArray("confirmed_facts");
        for (Fact fact : facts) {
            ObjectNode item = factArray.addObject().put("fact", fact.fact());
            ArrayNode sources = item.putArray("sources");
            fact.sources().forEach(sources::add);
        }
        ArrayNode conflictArray = node.putArray("conflicts");
        for (Conflict conflict : conflicts) {
            ObjectNode item = conflictArray.addObject().put("topic", conflict.topic());
            ArrayNode positions = item.putArray("positions");
            for (Position position : conflict.positions()) {
                positions.addObject().put("source", position.source()).put("claim", position.claim());
            }
            item.put("handling", conflict.handling());
        }
        putList(node, "new_information", news);
        putList(node, "background", background);
        putList(node, "inferences", inferences);
        putList(node, "gaps", gaps);
        putList(node, "consensus", consensus);
        return node;
    }

    private static JsonNode array(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isArray()) throw invalid("研究简报缺少数组字段：" + field);
        return value;
    }

    private static List<String> list(JsonNode node, String field) {
        List<String> values = new ArrayList<>();
        if (node.path(field).isMissingNode()) return values;
        for (JsonNode item : array(node, field)) {
            String text = item.asString("").strip();
            if (text.isEmpty()) continue;
            if (text.length() > 160) throw invalid("研究简报条目过长：" + field);
            values.add(text);
            if (values.size() > MAX_LIST) throw invalid("研究简报条目过多：" + field);
        }
        return values;
    }

    private static List<Integer> sources(JsonNode node, int sourceCount) {
        if (!node.isArray()) return List.of();
        Set<Integer> unique = new LinkedHashSet<>();
        for (JsonNode item : node) {
            int source = item.asInt(0);
            if (source < 1 || source > sourceCount) throw invalid("确认事实来源编号越界：" + source);
            unique.add(source);
        }
        return List.copyOf(unique);
    }

    private static String text(JsonNode node, String field, int min, int max) {
        String value = node.path(field).asString("").strip();
        if (value.length() < min || value.length() > max) {
            throw invalid("研究简报字段 " + field + " 长度应为 " + min + "-" + max);
        }
        return value;
    }

    private static List<String> clean(List<String> values) {
        if (values == null) return List.of();
        List<String> cleaned = new ArrayList<>();
        for (String value : values) {
            if (value != null && !value.isBlank()) cleaned.add(value.strip());
        }
        return List.copyOf(cleaned);
    }

    private static void putList(ObjectNode node, String field, List<String> values) {
        ArrayNode array = node.putArray(field);
        values.forEach(array::add);
    }

    private static HeronBusinessException invalid(String message) {
        return new HeronBusinessException(422, "article_research_brief_invalid", message);
    }
}
