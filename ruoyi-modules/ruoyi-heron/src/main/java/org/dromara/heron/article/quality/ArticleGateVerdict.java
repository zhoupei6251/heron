package org.dromara.heron.article.quality;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.List;

/**
 * 图文审核的明确终态：READY / READY_WITH_WARNINGS / NEEDS_REVIEW / BLOCKED。
 *
 * <p>四种状态互斥且必须给出原因与下一步动作，不把「独立复核没跑完」或「只有软门警告」
 * 包装成 READY，也不把非阻断的审美建议升级成阻断。事实硬门、结构/平台契约、无据断言
 * 与独立复核判负一律 {@link State#BLOCKED}；事实未完整复核时只能停在
 * {@link State#NEEDS_REVIEW}；全部通过但仍有非阻断建议时是 {@link State#READY_WITH_WARNINGS}。
 */
public record ArticleGateVerdict(State state, String reason, List<String> nextActions,
                                 int blockingIssues, int warningIssues) {

    public static final String SCHEMA = "heron-article-verdict/1";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public enum State { READY, READY_WITH_WARNINGS, NEEDS_REVIEW, BLOCKED }

    public ArticleGateVerdict {
        nextActions = nextActions == null ? List.of() : List.copyOf(nextActions);
    }

    /**
     * 依据质量报告（{@code heron-article-quality/1}）与独立复核状态判定终态。
     *
     * @param qualityReport          审核阶段产出的质量报告 JSON；含 scores.pass 与 issues
     * @param factGatePass           作者侧事实/证据链是否通过
     * @param semanticAvailable      独立语义复核是否可用（模型已配置且独立）
     * @param semanticComplete       是否覆盖全部 Claim（无截断、无失败批次）
     * @param contradicted           独立复核判定与原文矛盾的主张数
     * @param insufficient           独立复核判定证据不足的主张数
     * @param semanticEditorialPass  独立复核的编辑结论是否通过
     */
    public static ArticleGateVerdict evaluate(JsonNode qualityReport, boolean factGatePass,
                                              boolean semanticAvailable, boolean semanticComplete,
                                              long contradicted, long insufficient,
                                              boolean semanticEditorialPass) {
        int blocking = 0;
        int warnings = 0;
        List<String> blockingDetails = new ArrayList<>();
        List<String> warningDetails = new ArrayList<>();
        for (JsonNode issue : qualityReport == null ? null : qualityReport.path("issues")) {
            boolean blocks = issue.path("blocksPublish").asBoolean(false);
            String detail = issue.path("detail").asString("");
            if (blocks) {
                blocking++;
                if (!detail.isBlank() && blockingDetails.size() < 3) blockingDetails.add(detail);
            } else {
                warnings++;
                if (!detail.isBlank() && warningDetails.size() < 3) warningDetails.add(detail);
            }
        }
        boolean reportPass = qualityReport != null && qualityReport.path("scores").path("pass").asBoolean(false);
        if (!factGatePass || blocking > 0 || contradicted > 0) {
            List<String> actions = new ArrayList<>();
            if (blocking > 0) actions.add("按结构化问题清单做段落级修复后只复审改动段落");
            if (!factGatePass || contradicted > 0) actions.add("核对矛盾/无据主张并补齐冻结证据，必要时补充研究");
            return new ArticleGateVerdict(State.BLOCKED,
                "存在阻断项：" + (blockingDetails.isEmpty() ? "事实/证据或结构闸未通过" : String.join("；", blockingDetails)),
                actions, blocking, warnings);
        }
        if (!semanticAvailable || !semanticComplete) {
            return new ArticleGateVerdict(State.NEEDS_REVIEW,
                "独立事实复核" + (semanticAvailable ? "未覆盖全部主张" : "不可用") + "，不能以未完整复核冒充通过",
                List.of("确认独立审稿模型已配置且与作者模型不同，然后重试 quality.audit 补齐复核"),
                blocking, warnings);
        }
        if (insufficient > 0) {
            return new ArticleGateVerdict(State.NEEDS_REVIEW,
                "独立复核有 " + insufficient + " 条主张证据不足，需要人工确认或补充研究",
                List.of("人工复核证据不足的主张，补充证据或降低表述强度后重跑"),
                blocking, warnings);
        }
        if (!semanticEditorialPass) {
            return new ArticleGateVerdict(State.NEEDS_REVIEW,
                "独立编辑复核要求修改后再发",
                List.of("按独立编辑意见做有限局部修订并复审"),
                blocking, warnings);
        }
        // 事实、Claim 与硬门都通过，只是编辑/结构分低于自动发布线：冻结可预览候选，转人工复核，
        // 既不放宽 78 分自动发布线，也不让一篇事实安全的稿子因为软性分数差几分拿不到冻结版本。
        if (!reportPass) {
            return new ArticleGateVerdict(State.NEEDS_REVIEW,
                "硬门与独立事实复核均已通过，质量分低于自动发布线；可冻结预览稿等待人工复核，不得自动发布",
                List.of("人工查看质量报告与段落问题，按建议做有限局部修订后再复审；未达线前不进入自动发布"),
                blocking, warnings);
        }
        if (warnings > 0) {
            return new ArticleGateVerdict(State.READY_WITH_WARNINGS,
                "硬门全部通过，带 " + warnings + " 条非阻断建议：" + String.join("；", warningDetails),
                List.of("可进入发布准入；建议按警告项做一次局部润色（不阻断）"),
                blocking, warnings);
        }
        return new ArticleGateVerdict(State.READY, "事实、结构与编辑闸全部通过且独立复核完整",
            List.of("进入发布准入流程"), 0, 0);
    }

    public ObjectNode toJson() {
        ObjectNode node = JSON.createObjectNode();
        node.put("schema", SCHEMA);
        node.put("state", state.name());
        node.put("reason", reason);
        node.put("blockingIssues", blockingIssues);
        node.put("warningIssues", warningIssues);
        ArrayNode actions = node.putArray("nextActions");
        nextActions.forEach(actions::add);
        return node;
    }
}
