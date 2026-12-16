package org.dromara.heron.article.pipeline;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import org.dromara.heron.article.quality.ArticleQualityGate;
import static org.dromara.heron.article.pipeline.ArticleModelCall.JSON;

/**
 * 事实审核的一条结构化阻断：违规类型、严重度、证据与修复约束。
 *
 * <p>兼容旧字段：{@code paragraph / draft / source / fix} 分别等同于
 * {@code paragraph_id / actual_claim / evidence_quote} 与审稿建议改法。审稿给不出可定位原文时
 * 用 {@code evidence_insufficient} 明说，不允许拿编出来的引文充当证据。</p>
 *
 * @param issueId             本次审核内唯一编号，缺省按顺序补 F1、F2…
 * @param paragraph           段号，从 1 开始；0 表示无法解析
 * @param suggestedFix        审稿给的改法，只作修复规划的参考，不直接落稿
 */
record ArticleAuditFinding(String issueId, int paragraph, ViolationType type, Severity severity,
                           String actualClaim, List<Integer> evidenceCards, String evidenceQuote,
                           String violationReason, String requiredAction, String repairConstraints,
                           RepairStrategy suggestedStrategy, boolean evidenceInsufficient, String suggestedFix) {

    private static final Pattern DIGITS = Pattern.compile("\\d{1,3}");

    enum ViolationType {
        UNSUPPORTED_CLAIM, UNSUPPORTED_COMPARISON, EVIDENCE_CONTRADICTION, FACT_STRENGTH_EXAGGERATION,
        FACT_STRENGTH_WEAKENING, FALSE_UNCERTAINTY, LOGICAL_INCONSISTENCY, MISSING_EVIDENCE,
        SOURCE_ATTRIBUTION_ERROR, DUPLICATE_CONTENT, OTHER;

        /** 这几类要按原文恢复明确表述：修复时必须拿到能在冻结语料里逐字定位的原文。 */
        boolean restoresFromEvidence() {
            return this == EVIDENCE_CONTRADICTION || this == FACT_STRENGTH_WEAKENING
                || this == FALSE_UNCERTAINTY || this == SOURCE_ATTRIBUTION_ERROR;
        }

        /** 这几类的原句断言必须从正文消失，不能换个位置保留。 */
        boolean removesClaim() {
            return this == UNSUPPORTED_CLAIM || this == UNSUPPORTED_COMPARISON || this == FACT_STRENGTH_EXAGGERATION;
        }

        static ViolationType parse(String value) {
            if (value == null || value.isBlank()) return OTHER;
            try {
                return valueOf(value.strip().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return OTHER;
            }
        }
    }

    enum Severity {
        BLOCKER, MAJOR, MINOR;

        /** 写进 fact_findings 的就是阻断项；缺省或写错按 BLOCKER，不因字段缺失放行。 */
        static Severity parse(String value) {
            if (value == null || value.isBlank()) return BLOCKER;
            try {
                return valueOf(value.strip().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return BLOCKER;
            }
        }
    }

    /** 修复粒度：L1 改句、L2 按证据重建本段、L3 重组同卡章节。 */
    enum RepairStrategy {
        L1, L2, L3;

        /** 下一级；已是 L3 时返回 null，表示无处可升。 */
        RepairStrategy next() {
            return this == L3 ? null : values()[ordinal() + 1];
        }

        static RepairStrategy max(RepairStrategy a, RepairStrategy b) {
            if (a == null) return b;
            if (b == null) return a;
            return a.ordinal() >= b.ordinal() ? a : b;
        }

        /** 接受 "L2"、"l2"、"L2_EVIDENCE_REBUILD"；不认识时返回 {@code fallback}。 */
        static RepairStrategy parse(String value, RepairStrategy fallback) {
            if (value == null) return fallback;
            String text = value.strip().toUpperCase(Locale.ROOT);
            for (RepairStrategy strategy : values()) {
                if (text.startsWith(strategy.name())) return strategy;
            }
            return fallback;
        }
    }

    /** 复审时按段判断“同一问题再次出现”：审稿换了违规类型的叫法，段落仍未解除就要升级。 */
    String signature() {
        // 同一段可能有多个独立问题，不按段号把不同问题误升成同一次改动。
        return "p" + paragraph + ":" + type.name() + ":" + ArticleQualityGate.normalize(actualClaim);
    }

    String label() {
        return issueId + " 第 " + paragraph + " 段 " + type;
    }

    static List<ArticleAuditFinding> parse(JsonNode review) {
        var findings = new ArrayList<ArticleAuditFinding>();
        JsonNode items = review == null ? null : review.path("fact_findings");
        if (items == null || !items.isArray()) return findings;
        for (JsonNode item : items) {
            if (!item.isObject()) continue;
            String id = text(item, "issue_id", null);
            if (id.isBlank()) id = "F" + (findings.size() + 1);
            findings.add(new ArticleAuditFinding(id,
                paragraph(item.has("paragraph_id") ? item.path("paragraph_id") : item.path("paragraph")),
                ViolationType.parse(text(item, "violation_type", null)),
                Severity.parse(text(item, "severity", null)),
                text(item, "actual_claim", "draft"),
                cards(item.path("evidence_card_ids")),
                text(item, "evidence_quote", "source"),
                text(item, "violation_reason", null),
                text(item, "required_action", null),
                joined(item.path("repair_constraints")),
                RepairStrategy.parse(text(item, "suggested_repair_strategy", null), RepairStrategy.L1),
                item.path("evidence_insufficient").asBoolean(false),
                text(item, "fix", null)));
        }
        return findings;
    }

    ObjectNode toJson() {
        ObjectNode node = JSON.createObjectNode().put("issue_id", issueId).put("paragraph_id", paragraph)
            .put("violation_type", type.name()).put("severity", severity.name())
            .put("actual_claim", actualClaim).put("evidence_quote", evidenceQuote)
            .put("violation_reason", violationReason).put("required_action", requiredAction)
            .put("repair_constraints", repairConstraints)
            .put("suggested_repair_strategy", suggestedStrategy.name())
            .put("evidence_insufficient", evidenceInsufficient).put("auditor_fix", suggestedFix);
        var ids = node.putArray("evidence_card_ids");
        evidenceCards.forEach(ids::add);
        return node;
    }

    private static String text(JsonNode item, String name, String legacy) {
        JsonNode value = item.path(name);
        if ((value.isMissingNode() || value.isNull()) && legacy != null) value = item.path(legacy);
        return value.isString() ? value.asString().strip() : "";
    }

    private static String joined(JsonNode value) {
        if (value.isString()) return value.asString().strip();
        if (!value.isArray()) return "";
        var parts = new ArrayList<String>();
        for (JsonNode part : value) {
            if (part.isString() && !part.asString().isBlank()) parts.add(part.asString().strip());
        }
        return String.join("；", parts);
    }

    /** 段号接受 14、"14"、"p14"、"第14段"；解析不出时为 0，由调用方按越界处理。 */
    private static int paragraph(JsonNode value) {
        if (value.isIntegralNumber() && value.canConvertToInt()) return value.asInt();
        if (!value.isString()) return 0;
        Matcher matcher = DIGITS.matcher(value.asString());
        return matcher.find() ? Integer.parseInt(matcher.group()) : 0;
    }

    private static List<Integer> cards(JsonNode value) {
        var cards = new ArrayList<Integer>();
        if (!value.isArray()) return cards;
        for (JsonNode item : value) {
            int card = paragraph(item);
            if (card > 0 && !cards.contains(card)) cards.add(card);
        }
        return List.copyOf(cards);
    }
}
