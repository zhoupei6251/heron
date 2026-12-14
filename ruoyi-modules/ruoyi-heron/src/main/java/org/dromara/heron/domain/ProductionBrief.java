package org.dromara.heron.domain;

import org.dromara.common.core.utils.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 制片 → 导演交接的制作单，冻结进 {@code input_snapshot.productionBrief}。
 *
 * <p>完整制片 Agent 未落地前，由 {@code VideoProductionDomain}
 * 在创意引擎冻结路径按作品标题与选题自动生成最小契约。
 *
 * <p>{@code accountProfile} 是创建 Run 前冻结的账号画像引用（账号、版本、内容哈希）；
 * 旧制作单 JSON 没有该键时解析与 {@link #hasPendingEvidence} 行为不变。画像红线只作为
 * 创作限制，不进证据清单，不被当成事实引用。
 */
public record ProductionBrief(
    String question,
    List<EvidenceItem> evidence,
    List<String> mustExplain,
    ExpressionHints expressionHints,
    AccountProfileRef accountProfile
) {

    public record EvidenceItem(String ref, String status, String note) { }

    /**
     * 制片给导演的表达偏好。{@code hookType} 是可选的钩子类型偏好（五选一），
     * 只影响导演从哪种开场里挑，不改变事实与输出规格。
     *
     * <p>{@code narrationMode} 是可选的音轨表达方式（{@code voiceover} 讲解口播 / {@code music} 纯配乐），
     * 与看板、动画同属表达方式；空或 {@code auto} 表示交给叙事模型按题材选。
     */
    public record ExpressionHints(String preference, List<String> constraints, String hookType, String narrationMode) {
        /** 兼容旧制作单：没有钩子类型偏好。 */
        public ExpressionHints(String preference, List<String> constraints) {
            this(preference, constraints, null, null);
        }

        /** 兼容旧制作单：没有音轨模式偏好。 */
        public ExpressionHints(String preference, List<String> constraints, String hookType) {
            this(preference, constraints, hookType, null);
        }
    }

    /** 兼容旧调用：没有冻结账号画像引用。 */
    public ProductionBrief(String question, List<EvidenceItem> evidence,
                           List<String> mustExplain, ExpressionHints expressionHints) {
        this(question, evidence, mustExplain, expressionHints, null);
    }

    /** 序列化为冻结 JSON 节点；无有效 question 时返回 null（不写键）。 */
    public Map<String, Object> toMap() {
        if (StringUtils.isBlank(question)) {
            return null;
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("question", question.strip());
        List<Map<String, Object>> ev = new ArrayList<>();
        if (evidence != null) {
            for (EvidenceItem item : evidence) {
                if (item == null || StringUtils.isBlank(item.ref())) {
                    continue;
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("ref", item.ref());
                row.put("status", StringUtils.isBlank(item.status()) ? "ready" : item.status());
                if (StringUtils.isNotBlank(item.note())) {
                    row.put("note", item.note());
                }
                ev.add(row);
            }
        }
        root.put("evidence", ev);
        if (mustExplain != null && !mustExplain.isEmpty()) {
            root.put("mustExplain", List.copyOf(mustExplain));
        }
        if (expressionHints != null
            && (StringUtils.isNotBlank(expressionHints.preference())
            || StringUtils.isNotBlank(expressionHints.hookType())
            || StringUtils.isNotBlank(expressionHints.narrationMode())
            || expressionHints.constraints() != null && !expressionHints.constraints().isEmpty())) {
            Map<String, Object> hints = new LinkedHashMap<>();
            if (StringUtils.isNotBlank(expressionHints.preference())) {
                hints.put("preference", expressionHints.preference());
            }
            if (StringUtils.isNotBlank(expressionHints.hookType())) {
                hints.put("hookType", expressionHints.hookType());
            }
            if (StringUtils.isNotBlank(expressionHints.narrationMode())) {
                // 人工指定的音轨方式必须进冻结输入，否则导演阶段读不到，只能落回模型自选。
                hints.put("narrationMode", expressionHints.narrationMode().strip());
            }
            if (expressionHints.constraints() != null && !expressionHints.constraints().isEmpty()) {
                hints.put("constraints", List.copyOf(expressionHints.constraints()));
            }
            root.put("expressionHints", hints);
        }
        if (accountProfile != null && !accountProfile.isBlank()) {
            Map<String, Object> ref = new LinkedHashMap<>();
            if (accountProfile.accountId() != null) {
                ref.put("accountId", accountProfile.accountId());
            }
            if (accountProfile.version() != null) {
                ref.put("version", accountProfile.version());
            }
            if (accountProfile.contentHash() != null) {
                ref.put("contentHash", accountProfile.contentHash());
            }
            root.put("accountProfile", ref);
        }
        return root;
    }

    /** 存在 {@code pending} 证据时不允许进入导演阶段（预留闸）。 */
    public static boolean hasPendingEvidence(Map<String, Object> briefNode) {
        if (briefNode == null) {
            return false;
        }
        Object raw = briefNode.get("evidence");
        if (!(raw instanceof List<?> list)) {
            return false;
        }
        for (Object row : list) {
            if (row instanceof Map<?, ?> map && "pending".equals(String.valueOf(map.get("status")))) {
                return true;
            }
        }
        return false;
    }
}
