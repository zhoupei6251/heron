package org.dromara.heron.article.pipeline;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.dromara.heron.article.claim.NumericTokens;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.visual.VisualDatum;
import org.dromara.heron.domain.visual.VisualKind;
import org.dromara.heron.domain.visual.VisualRoute;
import org.dromara.heron.domain.visual.VisualSpec;
import org.dromara.heron.kernel.illustration.style.StyleCardRegistry;
import org.dromara.heron.kernel.visual.VisualSpecs;
import org.dromara.heron.kernel.visual.VisualThemes;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 图文视觉契约：{@code visual_kind} / {@code visual_route} 的闭集回填、越权校验、
 * 题材路由偏好、主题可用性与代码绘图的 spec/绑定构造。
 *
 * <p>旧计划没有 {@code visual_kind} 时按 {@code image_role} 回填，并标记为继承值，
 * 运行期继续走原有检索/生图链；新契约只对模型显式输出的 {@code visual_kind} 生效。</p>
 */
final class ArticleVisualContract {

    static final String KIND_FIELD = "visual_kind";
    static final String ROUTE_FIELD = "visual_route";
    static final String KIND_INHERITED_FIELD = "visual_kind_inherited";
    static final String THEME_FIELD = "visual_theme";
    static final String REF_FIELD = "visual_ref";
    static final String EVIDENCE_FIELD = "visual_evidence";
    static final String TITLE_FIELD = "visual_title";
    static final String FORMAT_FIELD = "visual_format";
    static final String TOPIC_FIELD = "visual_topic";

    /** 与部署默认风格卡一致；未写风格卡时作为代码绘图主题的最后兜底。 */
    static final String DEFAULT_STYLE_CARD = "plain-sketch";
    static final String DEFAULT_ASPECT = "16:9";

    /** 数据、知识、实用指南类格式：概念插画优先代码绘图。 */
    private static final Set<String> CODE_FIRST_FORMATS = Set.of("data-story", "knowledge", "practical-guide",
        "deep-explainer");
    private static final Set<String> CODE_FIRST_TOPICS = Set.of("DATA_STORY", "TREND_ANALYSIS", "KNOWLEDGE",
        "SCIENCE", "PRACTICAL_GUIDE", "COMPARISON");
    private static final Set<String> GENERATE_FIRST_TOPICS = Set.of("HOT_NEWS", "BREAKING_NEWS", "HUMAN_STORY",
        "HISTORY_STORY", "INDUSTRY_ANALYSIS", "EXPLAINER");

    private ArticleVisualContract() {
    }

    /** 把旧 {@code image_role} 映射到闭集 {@code visual_kind}。 */
    static VisualKind kindFromRole(String role) {
        String value = role == null ? "" : role.strip().toLowerCase(Locale.ROOT);
        return switch (value) {
            case "concept" -> VisualKind.CONCEPT_ILLUSTRATION;
            case "history" -> VisualKind.HISTORY_PHOTO;
            case "science" -> VisualKind.SCIENCE_PHOTO;
            default -> VisualKind.SCENE_PHOTO;
        };
    }

    static String roleForKind(VisualKind kind) {
        if (kind == null) return "scene";
        return switch (kind) {
            case HISTORY_PHOTO -> "history";
            case SCIENCE_PHOTO -> "science";
            case CONCEPT_ILLUSTRATION -> "concept";
            default -> "scene";
        };
    }

    /** 模型显式写出的闭集值；继承回填或缺失时返回空。 */
    static Optional<VisualKind> explicitKind(JsonNode node) {
        if (node == null || !node.has(KIND_FIELD) || node.path(KIND_INHERITED_FIELD).asBoolean(false)) {
            return Optional.empty();
        }
        return VisualKind.parse(node.path(KIND_FIELD).asString(""));
    }

    /** 运行期有效类型：显式值优先，缺失时按旧 {@code image_role} 回填。 */
    static VisualKind effectiveKind(JsonNode node) {
        return explicitKind(node).orElseGet(() -> kindFromRole(node == null ? "" : node.path("image_role").asString("")));
    }

    static Optional<VisualRoute> explicitRoute(JsonNode node) {
        if (node == null || !node.has(ROUTE_FIELD) || node.path(ROUTE_FIELD).isNull()) return Optional.empty();
        return VisualRoute.parse(node.path(ROUTE_FIELD).asString(""));
    }

    /** 运行期显式路由：写了但不在闭集时具名拒绝 {@code visual_spec_invalid}。 */
    static Optional<VisualRoute> requireExplicitRoute(JsonNode node) {
        if (node == null || !node.has(ROUTE_FIELD) || node.path(ROUTE_FIELD).isNull()) return Optional.empty();
        String raw = node.path(ROUTE_FIELD).asString("").strip();
        if (!node.path(ROUTE_FIELD).isTextual() || VisualRoute.parse(raw).isEmpty()) {
            throw new HeronBusinessException(409, "visual_spec_invalid",
                "配图路由不在闭集（visual_spec_invalid）：" + raw + "；只能是 code、generate 或 search");
        }
        return VisualRoute.parse(raw);
    }

    static String planTheme(JsonNode plan, JsonNode intent) {
        String briefCard = intent.path("illustration_brief").path("style_card").asString("").strip();
        if (!briefCard.isEmpty()) return briefCard;
        String selected = plan.path("visual_direction").path("selected").asString("").strip();
        if (!selected.isEmpty()) return selected;
        return DEFAULT_STYLE_CARD;
    }

    static String paragraphTheme(JsonNode part) {
        String theme = part.path(THEME_FIELD).asString("").strip();
        if (!theme.isEmpty()) return theme;
        String briefCard = part.path("illustration_brief").path("style_card").asString("").strip();
        if (!briefCard.isEmpty()) return briefCard;
        return DEFAULT_STYLE_CARD;
    }

    /** 策划阶段把缺失的 {@code visual_kind} 按旧 {@code image_role} 回填并标记继承来源。 */
    static void freezeVisualKinds(JsonNode plan) {
        if (!(plan instanceof ObjectNode root)) return;
        JsonNode intents = root.path("image_intents");
        if (!intents.isArray()) return;
        for (JsonNode item : intents) {
            if (!(item instanceof ObjectNode intent)) continue;
            String explicit = intent.path(KIND_FIELD).asString("").strip();
            if (explicit.isEmpty() || intent.path(KIND_INHERITED_FIELD).asBoolean(false)) {
                intent.put(KIND_FIELD, kindFromRole(intent.path("image_role").asString("")).code());
                intent.put(KIND_INHERITED_FIELD, true);
            } else {
                intent.remove(KIND_INHERITED_FIELD);
                VisualKind.parse(explicit).ifPresent(kind -> intent.put(KIND_FIELD, kind.code()));
            }
        }
    }

    /** 策划阶段冻结主题策略 id，供草稿阶段按题材判断概念插画首选路线。 */
    static void freezeTopicIntoPlan(JsonNode plan, String topicId) {
        if (plan instanceof ObjectNode node && topicId != null && !topicId.isBlank()) {
            node.put("topic_strategy_id", topicId.strip());
        }
    }

    /**
     * 校验单条配图意图的视觉契约：闭集、路由越权与代码路线主题映射。
     * 旧计划缺少 {@code visual_kind} 时不检查新契约，保持兼容。
     */
    static void collectIntentIssues(JsonNode plan, JsonNode intent, int index, List<String> issues,
                                    StyleCardRegistry styles) {
        String prefix = "配图意图第 " + (index + 1) + " 条";
        String rawKind = intent.has(KIND_FIELD) ? intent.path(KIND_FIELD).asString("").strip() : "";
        VisualKind kind = null;
        if (intent.has(KIND_FIELD)) {
            if (!intent.path(KIND_FIELD).isTextual() || VisualKind.parse(rawKind).isEmpty()) {
                issues.add(prefix + "的 visual_kind「" + rawKind + "」不在闭集（visual_kind_invalid）：可用 "
                    + allowedKinds());
            } else {
                kind = VisualKind.parse(rawKind).orElse(null);
            }
        }
        VisualRoute route = null;
        if (intent.has(ROUTE_FIELD) && !intent.path(ROUTE_FIELD).isNull()) {
            String rawRoute = intent.path(ROUTE_FIELD).asString("").strip();
            if (!intent.path(ROUTE_FIELD).isTextual() || VisualRoute.parse(rawRoute).isEmpty()) {
                issues.add(prefix + "的 visual_route「" + rawRoute + "」只能是 code、generate 或 search（visual_route_invalid）");
            } else {
                route = VisualRoute.parse(rawRoute).orElse(null);
            }
        }
        boolean explicitKind = intent.has(KIND_FIELD);
        if (!explicitKind) {
            kind = kindFromRole(intent.path("image_role").asString(""));
        }
        if (kind == null) return;
        if (route != null) {
            String conflict = routeConflict(kind, route);
            if (conflict != null) {
                issues.add(prefix + "的 " + conflict);
            }
        }
        boolean usesCode = kind.programmatic()
            || (kind == VisualKind.CONCEPT_ILLUSTRATION && route == VisualRoute.CODE);
        if (explicitKind && usesCode) {
            String theme = planTheme(plan, intent);
            String styleIssue = themeIssue(theme, styles);
            if (styleIssue != null) {
                issues.add(prefix + "的" + styleIssue);
            }
        }
    }

    /** 越权路由的说明；合法返回 null。 */
    static String routeConflict(VisualKind kind, VisualRoute route) {
        if (route == null) return null;
        if (kind.programmatic()) {
            return route == VisualRoute.CODE ? null
                : "visual_route=" + route.code() + " 越权（structured_route_conflict）：结构化视觉 visual_kind="
                    + kind.code() + " 只接受 code";
        }
        return switch (kind) {
            case SCENE_PHOTO, HISTORY_PHOTO, SCIENCE_PHOTO ->
                route == VisualRoute.SEARCH ? null
                    : "visual_route=" + route.code() + " 越权（route_conflict）：" + kind.code() + " 只接受 search";
            case CONCEPT_ILLUSTRATION ->
                route == VisualRoute.CODE || route == VisualRoute.GENERATE ? null
                    : "visual_route=" + route.code() + " 越权（route_conflict）：concept_illustration 只接受 code 或 generate";
            case ATMOSPHERE ->
                route == VisualRoute.GENERATE || route == VisualRoute.SEARCH ? null
                    : "visual_route=" + route.code() + " 越权（route_conflict）：atmosphere 不可走 code";
            default -> null;
        };
    }

    static String themeIssue(String theme, StyleCardRegistry styles) {
        String value = theme == null ? "" : theme.strip();
        if (value.isEmpty()) {
            return "代码路线缺少风格卡主题（article_visual_theme_missing）";
        }
        if (styles != null && !styles.ids().contains(value)) {
            return "风格卡「" + value + "」未登记（article_illustration_style_card_unknown）；可用风格卡："
                + String.join("、", styles.ids());
        }
        if (!VisualThemes.supports(value)) {
            return "风格卡「" + value + "」没有代码绘图主题映射（visual_theme_unknown）：只走生图或换用有主题映射的风格卡；"
                + "可用主题：" + String.join("、", VisualThemes.ids());
        }
        return null;
    }

    static String allowedKinds() {
        List<String> codes = new ArrayList<>();
        for (VisualKind kind : VisualKind.values()) codes.add(kind.code());
        return String.join("、", codes);
    }

    /** 概念插画是否优先代码绘图：先看题材，再看文章格式与题材类别。 */
    static boolean codeFirst(String formatId, String topicId, String category) {
        String topic = topicId == null ? "" : topicId.strip().toUpperCase(Locale.ROOT);
        if (CODE_FIRST_TOPICS.contains(topic)) return true;
        if (GENERATE_FIRST_TOPICS.contains(topic)) return false;
        String format = formatId == null ? "" : formatId.strip().toLowerCase(Locale.ROOT);
        if (CODE_FIRST_FORMATS.contains(format)) return true;
        return "knowledge".equalsIgnoreCase(category == null ? "" : category.strip());
    }

    /** 运行期路由顺序：结构化只 [code]；检索类只 [search]；概念插画按首选与备选排列。 */
    static List<VisualRoute> routeSequence(VisualKind kind, Optional<VisualRoute> explicitRoute,
                                            String formatId, String topicId, String category, String theme,
                                            boolean themeSupported) {
        Optional<VisualRoute> route = explicitRoute;
        if (explicitRoute.isPresent()) {
            if (explicitRoute.get() == VisualRoute.CODE && !themeSupported) {
                throw new HeronBusinessException(409, "visual_spec_invalid",
                    "代码路线缺少可用主题（visual_spec_invalid）：风格卡「" + theme + "」没有代码绘图主题映射");
            }
            String conflict = routeConflict(kind, explicitRoute.get());
            if (conflict != null) {
                throw new HeronBusinessException(409, "visual_spec_invalid", "配图路由越权（visual_spec_invalid）：" + conflict);
            }
        }
        if (kind.programmatic()) {
            if (explicitRoute.isPresent() && explicitRoute.get() != VisualRoute.CODE) {
                throw new HeronBusinessException(409, "visual_spec_invalid",
                    "结构化视觉只接受 code（visual_spec_invalid）");
            }
            if (!themeSupported) {
                throw new HeronBusinessException(409, "visual_spec_invalid",
                    "结构化视觉缺少代码主题（visual_spec_invalid）：风格卡「" + theme + "」不可用");
            }
            return List.of(VisualRoute.CODE);
        }
        return switch (kind) {
            case SCENE_PHOTO, HISTORY_PHOTO, SCIENCE_PHOTO -> {
                if (route.isPresent() && route.get() != VisualRoute.SEARCH) {
                    throw new HeronBusinessException(409, "visual_spec_invalid", "检索类视觉只接受 search（visual_spec_invalid）");
                }
                yield List.of(VisualRoute.SEARCH);
            }
            case ATMOSPHERE -> {
                if (route.isPresent() && route.get() == VisualRoute.CODE) {
                    throw new HeronBusinessException(409, "visual_spec_invalid", "atmosphere 不可走 code（visual_spec_invalid）");
                }
                if (route.isPresent() && route.get() == VisualRoute.SEARCH) yield List.of(VisualRoute.SEARCH);
                yield List.of(VisualRoute.GENERATE, VisualRoute.SEARCH);
            }
            case CONCEPT_ILLUSTRATION -> conceptRoutes(route, formatId, topicId, category, themeSupported);
            default -> throw new HeronBusinessException(409, "visual_spec_invalid",
                "未登记的视觉类型（visual_spec_invalid）：" + kind.code());
        };
    }

    private static List<VisualRoute> conceptRoutes(Optional<VisualRoute> route, String formatId, String topicId,
                                                   String category, boolean themeSupported) {
        if (route.isPresent()) {
            if (route.get() == VisualRoute.SEARCH) {
                throw new HeronBusinessException(409, "visual_spec_invalid",
                    "concept_illustration 只接受 code 或 generate（visual_spec_invalid）");
            }
            if (route.get() == VisualRoute.CODE) {
                return themeSupported ? List.of(VisualRoute.CODE, VisualRoute.GENERATE) : List.of(VisualRoute.GENERATE);
            }
            return themeSupported ? List.of(VisualRoute.GENERATE, VisualRoute.CODE) : List.of(VisualRoute.GENERATE);
        }
        boolean codeFirst = codeFirst(formatId, topicId, category);
        if (!themeSupported) return List.of(VisualRoute.GENERATE);
        return codeFirst ? List.of(VisualRoute.CODE, VisualRoute.GENERATE)
            : List.of(VisualRoute.GENERATE, VisualRoute.CODE);
    }

    /** 把策划冻结的视觉字段带入草稿段落；只对显式写了 {@code visual_kind} 的新契约生效。 */
    static void freezeParagraphVisual(JsonNode plan, int section, ObjectNode part) {
        JsonNode intent = intentForSection(plan, section);
        Optional<VisualKind> kind = intent == null ? Optional.empty() : explicitKind(intent);
        if (kind.isEmpty()) {
            for (String field : List.of(KIND_FIELD, ROUTE_FIELD, THEME_FIELD, REF_FIELD, EVIDENCE_FIELD,
                TITLE_FIELD, FORMAT_FIELD, TOPIC_FIELD)) {
                part.remove(field);
            }
            return;
        }
        part.put(KIND_FIELD, kind.get().code());
        String rawRoute = intent.path(ROUTE_FIELD).asString("").strip();
        if (intent.path(ROUTE_FIELD).isTextual() && !rawRoute.isEmpty()) part.put(ROUTE_FIELD, rawRoute);
        else part.remove(ROUTE_FIELD);
        String theme = planTheme(plan, intent);
        if (!theme.isBlank()) part.put(THEME_FIELD, theme);
        JsonNode card = plan.path("evidence_cards").path(Math.max(0, section - 1));
        String ref = valueAt(intent, "claim_id", "claimId", "ref");
        if (ref.isEmpty()) ref = valueAt(card, "claim_id", "claimId");
        part.put(REF_FIELD, ref.isEmpty() ? evidenceRef(section) : ref);
        if (card.isObject()) {
            ObjectNode evidence = part.putObject(EVIDENCE_FIELD);
            evidence.put("claim", card.path("claim").asString(""));
            evidence.put("quote", card.path("quote").asString(""));
        }
        String title = intent.path("caption_hint").asString("").strip().replaceFirst("^资料图[：:]\\s*", "");
        if (title.isBlank()) title = plan.path("outline").path(Math.max(0, section - 1)).asString("").strip();
        if (!title.isBlank()) part.put(TITLE_FIELD, title.length() > 60 ? title.substring(0, 60) : title);
        String format = plan.path("format_profile_id").asString("").strip();
        if (!format.isBlank()) part.put(FORMAT_FIELD, format);
        String topic = plan.path("topic_strategy_id").asString("").strip();
        if (!topic.isBlank()) part.put(TOPIC_FIELD, topic);
    }

    static JsonNode intentForSection(JsonNode plan, int section) {
        for (JsonNode intent : plan.path("image_intents")) {
            if (intent.path("section").asInt(0) == section) return intent;
        }
        return null;
    }

    static String evidenceRef(int section) {
        return "claim:card-" + section;
    }

    /** 从段落/简报/证据卡构造共享 {@code VisualSpec}；数据项逐个绑定同一个证据卡引文键。 */
    static VisualSpec buildSpec(JsonNode part, VisualKind kind, String theme) {
        String ref = bindingRef(part);
        boolean bound = !ref.isEmpty() && evidenceBound(part);
        if (ref.isEmpty()) ref = "unbound";
        JsonNode brief = part.path("illustration_brief");
        String anchor = brief.path("anchor").asString("").strip();
        String structure = brief.path("structure_type").asString("").strip();
        String metaphor = brief.path("metaphor").asString("").strip();
        // 代码图标题优先用中文 visual_title；英文 anchor 只作生图锚点与旧数据兜底，避免长英文标题在画布上溢出。
        String title = part.path(TITLE_FIELD).asString("").strip();
        if (title.isEmpty()) title = anchor;
        if (title.isEmpty()) title = part.path("image_query").asString("").strip();
        if (title.isEmpty()) title = "图文示意";
        if (title.length() > 80) title = title.substring(0, 80);
        String subtitle = !metaphor.isEmpty() ? metaphor : structure;
        if (subtitle.length() > 160) subtitle = subtitle.substring(0, 160);
        List<String> labels = texts(brief.path("labels"));
        List<String> elements = texts(brief.path("elements"));
        String keyBase = structure.isBlank() ? "要点" : structure;
        if (keyBase.length() > 40) keyBase = keyBase.substring(0, 40);
        var data = new ArrayList<VisualDatum>();
        var tokens = new ArrayList<>(NumericTokens.extract(part.path("text").asString("")));
        int maxItems = kind.programmatic() ? 30 : 12;
        boolean textKind = kind.programmatic() && kind != VisualKind.CHART && kind != VisualKind.COMPARISON;
        if (textKind || kind == VisualKind.CONCEPT_ILLUSTRATION) {
            // textKind 的步骤/卡片按中文 labels 逐个展示；英文 elements 只在 labels 全缺时兜底，避免英文画面元素被当标注渲染。
            int size = Math.min(textKind && labels.isEmpty() ? elements.size() : labels.size(), 12);
            for (int i = 0; i < size; i++) {
                String label = i < labels.size() ? labels.get(i) : elements.get(i);
                if (label.length() > 60) label = label.substring(0, 60);
                data.add(new VisualDatum(keyBase, label, "", "", ref));
            }
        }
        // 叙述型步骤/时间轴/知识卡的条目来自 labels；正文数字再追加会凭空多出步骤，撑爆卡片布局。
        for (int i = 0; !textKind && i < tokens.size() && data.size() < maxItems; i++) {
            String token = tokens.get(i);
            if (token.length() > 40) continue;
            String label = !labels.isEmpty() ? labels.get(i % labels.size()) : !anchor.isEmpty() ? anchor : "关键数据";
            if (label.length() > 60) label = label.substring(0, 60);
            String value = token;
            String unit = "";
            var parts = splitNumericToken(token);
            if (parts != null) {
                value = parts[0];
                unit = parts[1].length() > 16 ? "" : parts[1];
                if (!unit.isEmpty() && value.length() + unit.length() > 40) {
                    value = token;
                    unit = "";
                }
            }
            data.add(new VisualDatum(keyBase, label, value, unit, ref));
        }
        if (data.isEmpty()) {
            if (kind.programmatic() && labels.isEmpty() && elements.isEmpty() && bound) {
                throw new HeronBusinessException(409, "visual_ref_invalid",
                    "结构化视觉缺少可绑定的数据或标注（visual_ref_invalid）：" + kind.code());
            }
            String label = !labels.isEmpty() ? labels.getFirst() : !elements.isEmpty() ? elements.getFirst() : title;
            if (label.length() > 60) label = label.substring(0, 60);
            if (data.size() < maxItems) data.add(new VisualDatum(keyBase, label, "", "", ref));
        }
        if (!kind.programmatic() && data.size() > 12) data = new ArrayList<>(data.subList(0, 12));
        if (bound) {
            String evidence = evidenceText(part);
            // 英文 elements 只在 labels 全缺时才会被当作展示标签；常规情况下不参与展示，也不该被数字闸误扫。
            String displayed = title + " " + subtitle + " " + String.join(" ", labels);
            if (labels.isEmpty() && (textKind || kind == VisualKind.CONCEPT_ILLUSTRATION)) {
                displayed += " " + String.join(" ", elements);
            }
            var unbound = unboundNumbers(displayed, evidence);
            if (!unbound.isEmpty()) {
                throw new HeronBusinessException(409, "visual_gate_failed",
                    "程序化视觉标题或标注含无绑定数字（visual_gate_failed / visual_ref_invalid）："
                        + String.join("、", unbound));
            }
        }
        long seed = brief.path("seed").isIntegralNumber() ? brief.path("seed").asLong()
            : Integer.toUnsignedLong((kind.code() + "|" + ref + "|" + title + "|" + structure + "|"
                + String.join(",", labels) + "|" + part.path("image_query").asString("")).hashCode());
        VisualSpec spec = new VisualSpec(kind.code(), theme == null || theme.isBlank() ? DEFAULT_STYLE_CARD : theme,
            DEFAULT_ASPECT, title, subtitle, List.copyOf(data), seed);
        VisualSpecs.validate(spec);
        return spec;
    }

    private static final Pattern MAGNITUDE = Pattern.compile("^[+−-]?\\d+(?:\\.\\d+)?");

    /**
     * 英文简报（如 {@code "24-hour"}）会被 NumericTokens 抽成裸数字 {@code 24}，而中文证据常写成
     * {@code "24 小时"}；裸数字只要求量级在证据中出现，带单位或百分号的数字仍走严格 canonical 比对。
     */
    private static List<String> unboundNumbers(String displayed, String evidence) {
        var unbound = NumericTokens.unsupported(displayed, evidence);
        if (unbound.isEmpty()) return unbound;
        Set<String> magnitudes = new HashSet<>();
        for (String token : NumericTokens.extract(evidence)) {
            Matcher match = MAGNITUDE.matcher(normalizeMagnitude(token));
            if (match.find()) magnitudes.add(match.group());
        }
        return unbound.stream().filter(token -> {
            // 展示标签里的正号（如「速度+25%」）只是强调方向；证据写「提升了 25%」时按同值放行，负号仍严格比对。
            if (token.startsWith("+") && NumericTokens.unsupported(token.substring(1), evidence).isEmpty()) {
                return false;
            }
            String normalized = normalizeMagnitude(token);
            return !(MAGNITUDE.matcher(normalized).matches() && magnitudes.contains(normalized));
        }).toList();
    }

    private static String normalizeMagnitude(String token) {
        return token.replaceAll("[\\h,，]", "").replace('−', '-');
    }

    /** 每个 ref 允许的数字字符串集合；证据卡不存在或数字不匹配时返回 null 交给共享闸拒收。 */
    static Function<String, Set<String>> numbersByRef(JsonNode part) {
        String ref = bindingRef(part);
        boolean bound = !ref.isEmpty() && evidenceBound(part);
        Set<String> allowed = bound ? allowedNumbers(part) : null;
        return key -> ref.equals(key) ? allowed : null;
    }

    static String bindingRef(JsonNode part) {
        return valueAt(part, REF_FIELD, "claim_id", "claimId", "evidence_ref", "ref");
    }

    private static String evidenceText(JsonNode part) {
        JsonNode evidence = part.path(EVIDENCE_FIELD);
        String quote = evidence.path("quote").asString("").strip();
        String claim = evidence.path("claim").asString("").strip();
        if (!quote.isEmpty() || !claim.isEmpty()) return quote + " " + claim;
        return valueAt(part, "evidence_quote", "quote", "claim", "evidence_text", "evidence");
    }

    private static boolean evidenceBound(JsonNode part) {
        return !bindingRef(part).isEmpty() && !evidenceText(part).isBlank();
    }

    private static Set<String> allowedNumbers(JsonNode part) {
        String text = evidenceText(part);
        Set<String> raw = NumericTokens.extract(text);
        Set<String> allowed = new LinkedHashSet<>(raw);
        for (String token : raw) {
            allowed.add(token.replaceAll("[\\h,，]", "").replace('％', '%').replace('−', '-'));
            var parts = splitNumericToken(token);
            if (parts != null) allowed.add(parts[0]);
            if (token.endsWith("%") || token.endsWith("％")) {
                allowed.add(token.substring(0, token.length() - 1));
            }
        }
        return allowed;
    }

    /** 纯数值前缀 + 无数字单位（如「3 个」「50%」）拆成 value/unit；日期与区间保留原文。 */
    private static String[] splitNumericToken(String token) {
        if (token == null) return null;
        var matcher = java.util.regex.Pattern.compile("^([+−-]?\\d[\\d,，]*(?:\\.\\d+)?)\\s*(.*)$").matcher(token);
        if (!matcher.matches()) return null;
        String rest = matcher.group(2).strip();
        if (rest.chars().anyMatch(Character::isDigit)) return null;
        return new String[] {matcher.group(1), rest};
    }

    private static List<String> texts(JsonNode array) {
        List<String> values = new ArrayList<>();
        if (array != null && array.isArray()) {
            for (JsonNode item : array) {
                String text = item.asString("").strip();
                if (!text.isEmpty()) values.add(text);
            }
        }
        return List.copyOf(values);
    }

    static String valueAt(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = node.path(field).asString("").strip();
            if (!value.isEmpty()) return value;
        }
        return "";
    }
}
