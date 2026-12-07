package org.dromara.heron.content.article.application;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.config.properties.ArticleQualityProperties;
import org.dromara.heron.content.article.v2.ArticleClaim;
import org.dromara.heron.content.article.v2.ArticleDocument;
import org.dromara.heron.content.article.v2.ClaimLedger;
import org.dromara.heron.content.article.v2.EvidenceSnapshot;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 独立语义复核：用与作者分离的模型逐条判断 Claim，并给出编辑结论。
 *
 * <p>这是“证据定位”之外的语义层：确定性门禁只能证明文本在原文中出现过，不能证明
 * 主张与证据方向一致。模型不可用或输出不可解析时返回 unavailable，不伪造 PASS。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleQualityReviewService {

    public static final String SCHEMA = "heron-article-semantic/1";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> STATUSES = Set.of(
        "SUPPORTED", "CONTRADICTED", "INSUFFICIENT", "NOT_APPLICABLE");
    private static final String SYSTEM = """
        你是独立事实审稿人。只依据给定原文 Claim 证据判断，不使用外部知识，不替作者补全。
        对每条 Claim 输出 SUPPORTED（证据方向一致）、CONTRADICTED（证据与主张矛盾）、
        INSUFFICIENT（证据不足/定位不到）或 NOT_APPLICABLE（非事实主张）。
        同时给出编辑结论：文章是否可发布，问题必须具体到段落或 Claim。
        只输出 JSON，不要 Markdown：
        {"claims":[{"claimId":"","status":"SUPPORTED","reason":""}],
         "editorial":{"pass":true,"issues":[""]}}
        """;

    private final OpenAiModelClient llm;
    private final ArticleQualityProperties policy;

    /**
     * @param run      当前执行上下文；用于模型用量账本
     * @param document 待审文档
     * @param ledger   确定性 Claim 账本
     * @param snapshot 证据快照
     * @return 独立复核结果；未配置模型或调用失败时 available=false
     */
    public Result review(ProductionRunVo run, ArticleDocument document, ClaimLedger ledger,
                         EvidenceSnapshot snapshot) {
        String model = policy.getReviewerModel();
        if (model == null || model.isBlank()) {
            return unavailable("reviewer_model_not_configured");
        }
        if (model.equals(llm.modelName())) {
            // 同模型不能冒充独立审稿；配置错误按不可用处理，避免把作者自审写成独立结论。
            log.warn("独立审稿模型与作者模型相同，拒绝生成独立结论 model={}", model);
            return unavailable("reviewer_model_not_independent");
        }
        List<ArticleClaim> claims = limitedClaims(ledger);
        if (claims.isEmpty()) {
            return unavailable("claims_empty");
        }
        try {
            String output = llm.chat(run, "article.semantic-review", model, SYSTEM, payload(document, claims, snapshot));
            return parse(model, claims, output);
        } catch (RuntimeException e) {
            log.warn("独立语义复核失败，保持不可用 taskId={} model={} reason={}",
                run == null ? null : run.taskId(), model, e.toString());
            return unavailable("reviewer_call_failed");
        }
    }

    private String payload(ArticleDocument document, List<ArticleClaim> claims, EvidenceSnapshot snapshot) {
        ObjectNode root = JSON.createObjectNode();
        root.put("title", document.title());
        root.put("promptVersion", policy.getSemanticPromptVersion());
        ArrayNode body = root.putArray("body");
        for (ArticleDocument.ArticleBlock block : document.bodyBlocks()) {
            body.addObject().put("blockId", block.blockId()).put("text", clip(block.text(), 1200));
        }
        ArrayNode rows = root.putArray("claims");
        for (ArticleClaim claim : claims) {
            ObjectNode row = rows.addObject();
            row.put("claimId", claim.claimId()).put("blockId", claim.blockId())
                .put("type", claim.type()).put("text", claim.text());
            ArrayNode evidence = row.putArray("evidence");
            for (ArticleClaim.ClaimEvidence item : claim.evidence()) {
                evidence.addObject().put("segmentId", item.segmentId()).put("quote", clip(item.quote(), 500));
            }
        }
        root.put("sourceSegmentCount", snapshot.segments().size());
        return root.toString();
    }

    private Result parse(String model, List<ArticleClaim> claims, String output) {
        JsonNode root = readJson(output);
        if (root == null || !root.path("claims").isArray()) {
            return unavailable("reviewer_output_invalid");
        }
        Set<String> expected = new HashSet<>();
        claims.forEach(claim -> expected.add(claim.claimId()));
        List<ClaimVerdict> verdicts = new ArrayList<>();
        for (JsonNode node : root.path("claims")) {
            String claimId = node.path("claimId").asString("");
            String status = node.path("status").asString("").strip().toUpperCase();
            if (!expected.contains(claimId) || !STATUSES.contains(status)) {
                continue;
            }
            verdicts.add(new ClaimVerdict(claimId, status, node.path("reason").asString("")));
        }
        // 模型漏答不是 PASS：缺失条目按 INSUFFICIENT 补齐，让 ENFORCE 只能停在 NEEDS_REVIEW。
        Set<String> answered = new HashSet<>();
        verdicts.forEach(verdict -> answered.add(verdict.claimId()));
        for (ArticleClaim claim : claims) {
            if (!answered.contains(claim.claimId())) {
                verdicts.add(new ClaimVerdict(claim.claimId(), "INSUFFICIENT", "独立复核未覆盖该 Claim"));
            }
        }
        JsonNode editorial = root.path("editorial");
        List<String> editorialIssues = new ArrayList<>();
        editorial.path("issues").forEach(issue -> {
            if (issue.isString() && !issue.asString().isBlank()) editorialIssues.add(issue.asString());
        });
        boolean editorialPass = editorial.path("pass").asBoolean(false) && editorialIssues.isEmpty();
        Result result = new Result(true, model, policy.getSemanticPromptVersion(), List.copyOf(verdicts),
            editorialPass, List.copyOf(editorialIssues), json(model, verdicts, editorialPass, editorialIssues));
        log.info("独立语义复核完成 model={} claims={} contradicted={} insufficient={} editorialPass={}",
            model, verdicts.size(), result.contradicted(), result.insufficient(), editorialPass);
        return result;
    }

    private ObjectNode json(String model, List<ClaimVerdict> verdicts, boolean editorialPass,
                            List<String> editorialIssues) {
        ObjectNode root = JSON.createObjectNode();
        root.put("schema", SCHEMA);
        root.put("available", true);
        root.put("model", model);
        root.put("promptVersion", policy.getSemanticPromptVersion());
        root.put("editorialPass", editorialPass);
        ArrayNode issues = root.putArray("editorialIssues");
        editorialIssues.forEach(issues::add);
        ArrayNode rows = root.putArray("claims");
        int supported = 0;
        int contradicted = 0;
        int insufficient = 0;
        for (ClaimVerdict verdict : verdicts) {
            rows.addObject().put("claimId", verdict.claimId()).put("status", verdict.status())
                .put("reason", verdict.reason());
            switch (verdict.status()) {
                case "SUPPORTED" -> supported++;
                case "CONTRADICTED" -> contradicted++;
                case "INSUFFICIENT" -> insufficient++;
                default -> { }
            }
        }
        root.put("supported", supported);
        root.put("contradicted", contradicted);
        root.put("insufficient", insufficient);
        return root;
    }

    private Result unavailable(String reason) {
        ObjectNode root = JSON.createObjectNode();
        root.put("schema", SCHEMA);
        root.put("available", false);
        root.put("reason", reason);
        return new Result(false, null, policy.getSemanticPromptVersion(), List.of(), false,
            List.of(reason), root);
    }

    private List<ArticleClaim> limitedClaims(ClaimLedger ledger) {
        int limit = Math.max(0, policy.getMaxSemanticClaims());
        return ledger.claims().stream()
            .filter(claim -> !ArticleClaim.TYPE_BLOCK_COVERAGE.equals(claim.type()))
            .limit(limit).toList();
    }

    private static JsonNode readJson(String output) {
        if (output == null || output.isBlank()) return null;
        String text = output.strip();
        if (text.startsWith("```")) {
            int first = text.indexOf('\n');
            int last = text.lastIndexOf("```");
            if (first >= 0 && last > first) text = text.substring(first + 1, last).strip();
        }
        try {
            return JSON.readTree(text);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String clip(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max);
    }

    public record ClaimVerdict(String claimId, String status, String reason) { }

    public record Result(boolean available, String model, String promptVersion,
                         List<ClaimVerdict> claims, boolean editorialPass,
                         List<String> editorialIssues, ObjectNode json) {

        public long contradicted() {
            return claims.stream().filter(claim -> "CONTRADICTED".equals(claim.status())).count();
        }

        public long insufficient() {
            return claims.stream().filter(claim -> "INSUFFICIENT".equals(claim.status())).count();
        }

        public boolean factPass() {
            return available && contradicted() == 0 && insufficient() == 0;
        }
    }
}
