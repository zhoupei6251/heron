package org.dromara.heron.content.article.v2;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;

/**
 * 编辑意图：为什么写、写给谁、用什么叙事。与 ArticleDocument 的内容结构分离。
 *
 * <p>旧 plan JSON 可通过 {@link #fromLegacy(JsonNode)} 适配；新字段不改变旧发布链。
 * {@code accountProfileVersion}/{@code accountProfileHash} 是创建本次稿件前冻结的账号画像
 * 引用；读者、栏目、平台约束随计划一起落盘，画像后续改版不回改已冻结计划。
 */
public record ArticlePlan(String schemaVersion, String topicSnapshotId, String angleHash,
                          String reader, String readerPromise, String thesis, String counterpoint,
                          String narrativeType, String emotionalCurve, List<String> informationGain,
                          List<TitleCandidate> titleCandidates, List<PlanSection> sections,
                          String voiceProfileVersion, List<String> tabooAngles, String endingStrategy,
                          String category, int viralPotential, String skeleton, String hookFact,
                          String audience, List<String> topics, List<String> platforms,
                          String accountProfileVersion, String accountProfileHash) {

    public static final String SCHEMA = "heron-article-plan/2";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public ArticlePlan {
        schemaVersion = schemaVersion == null || schemaVersion.isBlank() ? SCHEMA : schemaVersion;
        reader = text(reader);
        readerPromise = text(readerPromise);
        thesis = text(thesis);
        counterpoint = text(counterpoint);
        narrativeType = text(narrativeType);
        emotionalCurve = text(emotionalCurve);
        informationGain = informationGain == null ? List.of() : List.copyOf(informationGain);
        titleCandidates = titleCandidates == null ? List.of() : List.copyOf(titleCandidates);
        sections = sections == null ? List.of() : List.copyOf(sections);
        tabooAngles = tabooAngles == null ? List.of() : List.copyOf(tabooAngles);
        endingStrategy = text(endingStrategy);
        category = text(category);
        skeleton = text(skeleton);
        hookFact = text(hookFact);
        audience = text(audience);
        topics = topics == null ? List.of() : List.copyOf(topics);
        platforms = platforms == null ? List.of() : List.copyOf(platforms);
        accountProfileVersion = text(accountProfileVersion);
        accountProfileHash = text(accountProfileHash);
    }

    public record TitleCandidate(String titleId, String type, String text, List<String> claimIds,
                                 String formula, String evidenceQuote) {
        public TitleCandidate {
            titleId = ArticlePlan.text(titleId);
            type = ArticlePlan.text(type);
            text = ArticlePlan.text(text);
            claimIds = claimIds == null ? List.of() : List.copyOf(claimIds);
            formula = ArticlePlan.text(formula);
            evidenceQuote = ArticlePlan.text(evidenceQuote);
        }
    }

    public record PlanSection(String sectionId, String purpose, List<String> claimIds,
                              String visualOpportunity) {
        public PlanSection {
            sectionId = ArticlePlan.text(sectionId);
            purpose = ArticlePlan.text(purpose);
            claimIds = claimIds == null ? List.of() : List.copyOf(claimIds);
            visualOpportunity = ArticlePlan.text(visualOpportunity);
        }
    }

    public static ArticlePlan fromLegacy(JsonNode plan) {
        if (plan == null || !plan.isObject()) {
            return new ArticlePlan(SCHEMA, "", "", "", "", "", "", "", "", List.of(), List.of(),
                List.of(), "", List.of(), "", "", 0, "", "", "", List.of(), List.of(), "", "");
        }
        List<TitleCandidate> titles = new ArrayList<>();
        JsonNode titleNodes = plan.path("title_candidates");
        for (int i = 0; i < titleNodes.size(); i++) {
            JsonNode item = titleNodes.get(i);
            titles.add(new TitleCandidate("title_" + (i + 1), item.path("formula").asString(""),
                item.path("text").asString(""), List.of(), item.path("formula").asString(""),
                item.path("evidence_quote").asString("")));
        }
        List<PlanSection> sections = new ArrayList<>();
        JsonNode outline = plan.path("outline");
        for (int i = 0; i < outline.size(); i++) {
            JsonNode item = outline.get(i);
            sections.add(new PlanSection("sec_" + (i + 1),
                item.isString() ? item.asString("") : item.path("purpose").asString(item.toString()),
                List.of(), item.path("visual_opportunity").asString("")));
        }
        List<String> gains = new ArrayList<>();
        JsonNode gainNodes = plan.path("information_gain");
        gainNodes.forEach(node -> gains.add(node.isString() ? node.asString("") : node.toString()));
        return new ArticlePlan(SCHEMA, plan.path("topic_snapshot_id").asString(""),
            plan.path("angle_hash").asString(""), plan.path("reader").asString(""),
            plan.path("promise").asString(""), plan.path("angle").asString(""),
            plan.path("counter").asString(""), plan.path("skeleton").asString(""),
            plan.path("emotional_curve").asString(""), gains, titles, sections,
            plan.path("voice_profile_version").asString(""), List.of(),
            plan.path("ending_question").asString(""), plan.path("category").asString(""),
            plan.path("viral_potential").asInt(0), plan.path("skeleton").asString(""),
            plan.path("hook_fact").asString(""),
            plan.path("audience").asString(""),
            stringList(plan, "topics"), stringList(plan, "platforms"),
            firstText(plan, "accountProfileVersion", "account_profile_version"),
            firstText(plan, "accountProfileHash", "account_profile_hash"));
    }

    public ObjectNode toJson() {
        ObjectNode root = JSON.createObjectNode();
        root.put("schemaVersion", schemaVersion);
        root.put("topicSnapshotId", topicSnapshotId);
        root.put("angleHash", angleHash);
        root.put("reader", reader);
        root.put("readerPromise", readerPromise);
        root.put("thesis", thesis);
        root.put("counterpoint", counterpoint);
        root.put("narrativeType", narrativeType);
        root.put("emotionalCurve", emotionalCurve);
        ArrayNode gains = root.putArray("informationGain");
        informationGain.forEach(gains::add);
        ArrayNode titles = root.putArray("titleCandidates");
        for (TitleCandidate title : titleCandidates) {
            ObjectNode node = titles.addObject();
            node.put("titleId", title.titleId()).put("type", title.type()).put("text", title.text())
                .put("formula", title.formula()).put("evidenceQuote", title.evidenceQuote());
            ArrayNode ids = node.putArray("claimIds");
            title.claimIds().forEach(ids::add);
        }
        ArrayNode sectionNodes = root.putArray("sections");
        for (PlanSection section : sections) {
            ObjectNode node = sectionNodes.addObject();
            node.put("sectionId", section.sectionId()).put("purpose", section.purpose())
                .put("visualOpportunity", section.visualOpportunity());
            ArrayNode ids = node.putArray("claimIds");
            section.claimIds().forEach(ids::add);
        }
        root.put("voiceProfileVersion", voiceProfileVersion);
        ArrayNode taboos = root.putArray("tabooAngles");
        tabooAngles.forEach(taboos::add);
        root.put("endingStrategy", endingStrategy);
        root.put("category", category);
        root.put("viralPotential", viralPotential);
        root.put("skeleton", skeleton);
        root.put("hookFact", hookFact);
        root.put("audience", audience);
        ArrayNode topicNodes = root.putArray("topics");
        topics.forEach(topicNodes::add);
        ArrayNode platformNodes = root.putArray("platforms");
        platforms.forEach(platformNodes::add);
        root.put("accountProfileVersion", accountProfileVersion);
        root.put("accountProfileHash", accountProfileHash);
        return root;
    }

    private static List<String> stringList(JsonNode plan, String key) {
        List<String> values = new ArrayList<>();
        JsonNode node = plan.path(key);
        if (node.isArray()) {
            node.forEach(item -> {
                String text = item == null ? "" : item.asString("");
                if (!text.isBlank()) {
                    values.add(text.strip());
                }
            });
        }
        return values;
    }

    private static String firstText(JsonNode plan, String camelKey, String snakeKey) {
        String camel = plan.path(camelKey).asString("");
        if (!camel.isBlank()) {
            return camel;
        }
        return plan.path(snakeKey).asString("");
    }

    private static String text(String value) {
        return value == null ? "" : value.strip();
    }
}
