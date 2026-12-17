package org.dromara.heron.article.workbench;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.config.properties.ArticleQualityProperties;
import org.dromara.heron.article.claim.ArticleClaim;
import org.dromara.heron.article.claim.ArticleDocument;
import org.dromara.heron.article.claim.ClaimLedger;
import org.dromara.heron.article.claim.EvidenceSnapshot;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 独立语义复核：用与作者分离的模型逐条判断 Claim，并给出编辑结论。
 *
 * <p>这是“证据定位”之外的语义层：确定性门禁只能证明文本在原文中出现过，不能证明
 * 主张与证据方向一致。模型不可用或输出不可解析时返回 unavailable，不伪造 PASS。
 *
 * <p>当前按 Claim 分批覆盖全文：每批记录输入/输出 SHA、模型、提示词版本和覆盖状态；
 * 任一批失败或超出预算时整体 complete=false，事实结论只能停在 PARTIAL_REVIEW/NEEDS_REVIEW，
 * 不再出现“只审前 40 条却当成全量审核”的静默截断。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleQualityReviewService {

    public static final String SCHEMA = "heron-article-semantic/3";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> STATUSES = Set.of("SUPPORTED", "CONTRADICTED", "INSUFFICIENT");
    private static final int DEFAULT_BATCH_SIZE = 20;
    private static final int MAX_SOURCE_CHARS = 24_000;
    private static final String SYSTEM = resource("/prompt/toutiao-article/semantic-review.md");

    private final OpenAiModelClient llm;
    private final ArticleQualityProperties policy;

    /**
     * @param run      当前执行上下文；用于模型用量账本
     * @param document 待审文档
     * @param ledger   确定性 Claim 账本
     * @param snapshot 证据快照
     * @return 独立复核结果；未配置模型、调用失败或批次不完整时 available/complete 明确为 false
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
        List<ArticleClaim> all = reviewableClaims(ledger);
        if (all.isEmpty()) {
            return unavailable("claims_empty");
        }
        int hardLimit = Math.max(0, policy.getMaxSemanticClaims());
        boolean truncated = hardLimit > 0 && all.size() > hardLimit;
        List<ArticleClaim> claims = truncated ? List.copyOf(all.subList(0, hardLimit)) : List.copyOf(all);
        List<List<ArticleClaim>> batches = partition(claims, batchSize());

        List<BatchOutcome> outcomes = new ArrayList<>();
        for (int index = 0; index < batches.size(); index++) {
            outcomes.add(reviewBatch(run, document, snapshot, model, index + 1, batches.get(index)));
        }
        return merge(model, all.size(), truncated, outcomes);
    }

    private BatchOutcome reviewBatch(ProductionRunVo run, ArticleDocument document, EvidenceSnapshot snapshot,
                                     String model, int batchNo, List<ArticleClaim> claims) {
        String payload = payload(document, claims, snapshot, batchNo == 1);
        String inputSha = DigestUtil.sha256Hex(payload.getBytes(StandardCharsets.UTF_8));
        RuntimeException last = null;
        int attempts = Math.max(1, Math.min(3, policy.getSemanticBatchAttempts()));
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                String output = llm.chat(run, "article.semantic-review.batch-" + batchNo, model, SYSTEM, payload);
                Parsed parsed = parse(model, claims, output);
                if (!parsed.valid()) {
                    last = new IllegalStateException(parsed.reason());
                    log.warn("独立语义复核第 {} 批输出无效，准备重试 attempt={}/{} reason={}",
                        batchNo, attempt, attempts, parsed.reason());
                    continue;
                }
                return BatchOutcome.succeeded(batchNo, claims, inputSha, parsed, policy);
            } catch (RuntimeException e) {
                last = e;
                log.warn("独立语义复核第 {} 批失败 attempt={}/{} claims={} reason={}",
                    batchNo, attempt, attempts, claims.size(), e.toString());
            }
        }
        String reason = last == null ? "reviewer_call_failed" : last.getMessage();
        return BatchOutcome.failed(batchNo, claims, inputSha, reason, policy);
    }

    private Parsed parse(String model, List<ArticleClaim> claims, String output) {
        JsonNode root = readJson(output);
        if (root == null || !root.path("claims").isArray()) {
            return Parsed.invalid("reviewer_output_invalid");
        }
        Set<String> pending = new LinkedHashSet<>();
        claims.forEach(claim -> pending.add(claim.claimId()));
        List<ClaimVerdict> verdicts = new ArrayList<>();
        for (JsonNode node : root.path("claims")) {
            String claimId = node.path("claimId").asString("");
            if (!pending.remove(claimId)) {
                return Parsed.invalid("reviewer_claim_id_unexpected_or_duplicate");
            }
            String status = node.path("status").asString("").strip().toUpperCase(Locale.ROOT);
            if (!STATUSES.contains(status)) {
                return Parsed.invalid("reviewer_claim_status_invalid:" + claimId);
            }
            verdicts.add(new ClaimVerdict(claimId, status, node.path("reason").asString("")));
        }
        if (!pending.isEmpty()) {
            return Parsed.invalid("reviewer_claim_ids_missing:" + String.join(",", pending));
        }
        JsonNode editorial = root.path("editorial");
        if (!editorial.path("pass").isBoolean() || !editorial.path("issues").isArray()) {
            return Parsed.invalid("reviewer_editorial_invalid");
        }
        List<String> editorialIssues = new ArrayList<>();
        for (JsonNode issue : editorial.path("issues")) {
            if (!issue.isString() || issue.asString().isBlank()) return Parsed.invalid("reviewer_issue_invalid");
            editorialIssues.add(issue.asString().strip());
        }
        List<String> suggestions = new ArrayList<>();
        if (editorial.path("suggestions").isArray()) {
            for (JsonNode suggestion : editorial.path("suggestions")) {
                if (suggestion.isString() && !suggestion.asString().isBlank()) suggestions.add(suggestion.asString().strip());
            }
        }
        boolean editorialPass = editorial.path("pass").asBoolean() && editorialIssues.isEmpty();
        String outputSha = DigestUtil.sha256Hex(output.getBytes(StandardCharsets.UTF_8));
        return new Parsed(true, "", verdicts, editorialPass, List.copyOf(editorialIssues), List.copyOf(suggestions), outputSha,
            model, policy.getSemanticPromptVersion());
    }

    private Result merge(String model, int expectedClaims, boolean truncated, List<BatchOutcome> outcomes) {
        List<ClaimVerdict> verdicts = new ArrayList<>();
        List<String> editorialIssues = new ArrayList<>();
        List<ObjectNode> batchJson = new ArrayList<>();
        boolean editorialPass = true;
        int failed = 0;
        int succeeded = 0;
        for (BatchOutcome outcome : outcomes) {
            batchJson.add(outcome.toJson());
            if (outcome.succeeded()) {
                succeeded++;
                verdicts.addAll(outcome.verdicts());
                editorialIssues.addAll(outcome.editorialIssues());
                editorialPass = editorialPass && outcome.editorialPass();
            } else {
                failed++;
                editorialPass = false;
                editorialIssues.add("独立复核第 " + outcome.batchNo() + " 批失败："
                    + (outcome.error() == null ? "reviewer_call_failed" : outcome.error()));
            }
        }
        Set<String> reviewedIds = new LinkedHashSet<>();
        verdicts.forEach(verdict -> reviewedIds.add(verdict.claimId()));
        int reviewed = Math.min(reviewedIds.size(), expectedClaims);
        boolean complete = !truncated && failed == 0 && reviewed >= expectedClaims;
        if (truncated) {
            editorialIssues.add("语义复核超出应急上限，仅覆盖 " + reviewed + "/" + expectedClaims + " 条 Claim");
        }
        Result result = new Result(true, model, policy.getSemanticPromptVersion(), List.copyOf(verdicts),
            editorialPass, List.copyOf(editorialIssues), complete, expectedClaims, reviewed,
            outcomes.size(), failed, truncated, json(model, verdicts, editorialPass, editorialIssues,
            complete, expectedClaims, reviewed, outcomes.size(), failed, truncated, batchJson));
        log.info("独立语义复核完成 model={} claims={}/{} batches={} failed={} contradicted={} insufficient={} complete={}",
            model, reviewed, expectedClaims, outcomes.size(), failed, result.contradicted(), result.insufficient(), complete);
        return result;
    }

    private ObjectNode json(String model, List<ClaimVerdict> verdicts, boolean editorialPass,
                            List<String> editorialIssues, boolean complete, int expectedClaims,
                            int reviewed, int batchCount, int failedBatches, boolean truncated,
                            List<ObjectNode> batches) {
        ObjectNode root = JSON.createObjectNode();
        root.put("schema", SCHEMA);
        root.put("available", true);
        root.put("complete", complete);
        root.put("status", truncated ? "TRUNCATED"
            : failedBatches > 0 ? "PARTIAL_REVIEW" : complete ? "COMPLETE" : "INCOMPLETE");
        root.put("model", model);
        root.put("promptVersion", policy.getSemanticPromptVersion());
        root.put("editorialPass", editorialPass);
        root.put("expectedClaims", expectedClaims);
        root.put("reviewedClaims", reviewed);
        root.put("batchCount", batchCount);
        root.put("failedBatches", failedBatches);
        ObjectNode coverage = root.putObject("coverage");
        coverage.put("expected", expectedClaims);
        coverage.put("reviewed", reviewed);
        coverage.put("ratio", expectedClaims == 0 ? 0.0 : (double) reviewed / expectedClaims);
        coverage.put("truncated", truncated);
        coverage.put("complete", complete);
        ArrayNode issues = root.putArray("editorialIssues");
        editorialIssues.forEach(issues::add);
        ArrayNode suggestions = root.putArray("editorialSuggestions");
        Set<String> unique = new LinkedHashSet<>();
        batches.forEach(batch -> batch.path("suggestions").forEach(item -> unique.add(item.asString())));
        unique.forEach(suggestions::add);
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
        root.put("notApplicable", 0);
        ArrayNode batchRows = root.putArray("batches");
        batches.forEach(batchRows::add);
        return root;
    }

    private Result unavailable(String reason) {
        ObjectNode root = JSON.createObjectNode();
        root.put("schema", SCHEMA);
        root.put("available", false);
        root.put("complete", false);
        root.put("status", "UNAVAILABLE");
        root.put("reason", reason);
        root.putObject("coverage").put("expected", 0).put("reviewed", 0)
            .put("ratio", 0.0).put("truncated", false).put("complete", false);
        return new Result(false, null, policy.getSemanticPromptVersion(), List.of(), false,
            List.of(reason), false, 0, 0, 0, 0, false, root);
    }

    private int batchSize() {
        int configured = policy.getSemanticBatchSize();
        return configured <= 0 ? DEFAULT_BATCH_SIZE : Math.min(configured, 50);
    }

    private static List<List<ArticleClaim>> partition(List<ArticleClaim> claims, int size) {
        List<List<ArticleClaim>> batches = new ArrayList<>();
        for (int start = 0; start < claims.size(); start += size) {
            batches.add(List.copyOf(claims.subList(start, Math.min(start + size, claims.size()))));
        }
        return batches;
    }

    private String payload(ArticleDocument document, List<ArticleClaim> claims, EvidenceSnapshot snapshot,
                           boolean fullReview) {
        ObjectNode root = JSON.createObjectNode();
        root.put("title", document.title());
        root.put("promptVersion", policy.getSemanticPromptVersion());
        // 首批还要核验未被数字、引语等规则提取的断言。后续批次只审各自的主张，避免重复送全文。
        root.put("fullReview", fullReview);
        if (fullReview) {
            root.put("sourceText", clip(snapshot.normalizedText(), MAX_SOURCE_CHARS));
            root.put("sourceTruncated", snapshot.normalizedText().length() > MAX_SOURCE_CHARS);
        }
        Set<String> blockIds = new LinkedHashSet<>();
        claims.forEach(claim -> blockIds.add(claim.blockId()));
        ArrayNode body = root.putArray("body");
        for (ArticleDocument.ArticleBlock block : document.bodyBlocks()) {
            if (!fullReview && !blockIds.contains(block.blockId())) continue;
            body.addObject().put("blockId", block.blockId()).put("text", block.text());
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

    private List<ArticleClaim> reviewableClaims(ClaimLedger ledger) {
        return ledger.claims().stream()
            .filter(claim -> !ArticleClaim.TYPE_BLOCK_COVERAGE.equals(claim.type()))
            .toList();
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
                         List<String> editorialIssues, boolean complete, int expectedClaims,
                         int reviewedClaims, int batchCount, int failedBatches, boolean truncated,
                         ObjectNode json) {

        public long contradicted() {
            return claims.stream().filter(claim -> "CONTRADICTED".equals(claim.status())).count();
        }

        public long insufficient() {
            return claims.stream().filter(claim -> "INSUFFICIENT".equals(claim.status())).count();
        }

        public boolean factPass() {
            return available && complete && claims.size() == expectedClaims
                && claims.stream().allMatch(claim -> "SUPPORTED".equals(claim.status()));
        }

        public double coverage() {
            return expectedClaims == 0 ? 0.0 : (double) reviewedClaims / expectedClaims;
        }
    }

    private record Parsed(boolean valid, String reason, List<ClaimVerdict> verdicts,
                          boolean editorialPass, List<String> editorialIssues, List<String> suggestions, String outputSha,
                          String model, String promptVersion) {
        static Parsed invalid(String reason) {
            return new Parsed(false, reason, List.of(), false, List.of(), List.of(), null, null, null);
        }
    }

    private record BatchOutcome(int batchNo, List<String> claimIds, boolean succeeded,
                                String inputSha256, String outputSha256, String model,
                                String promptVersion, List<ClaimVerdict> verdicts,
                                boolean editorialPass, List<String> editorialIssues, List<String> suggestions, String error) {

        static BatchOutcome succeeded(int batchNo, List<ArticleClaim> claims, String inputSha,
                                      Parsed parsed, ArticleQualityProperties policy) {
            return new BatchOutcome(batchNo, ids(claims), true, inputSha, parsed.outputSha(),
                parsed.model(), parsed.promptVersion(), parsed.verdicts(), parsed.editorialPass(),
                parsed.editorialIssues(), parsed.suggestions(), null);
        }

        static BatchOutcome failed(int batchNo, List<ArticleClaim> claims, String inputSha,
                                   String error, ArticleQualityProperties policy) {
            return new BatchOutcome(batchNo, ids(claims), false, inputSha, null,
                policy.getReviewerModel(), policy.getSemanticPromptVersion(), List.of(), false,
                List.of(), List.of(), error);
        }

        ObjectNode toJson() {
            ObjectNode node = JSON.createObjectNode();
            node.put("batchNo", batchNo);
            ArrayNode ids = node.putArray("claimIds");
            claimIds.forEach(ids::add);
            node.put("status", succeeded ? "SUCCEEDED" : "FAILED");
            node.put("inputSha256", inputSha256);
            node.put("outputSha256", outputSha256);
            node.put("model", model);
            node.put("promptVersion", promptVersion);
            node.put("reviewed", verdicts.size());
            node.put("editorialPass", editorialPass);
            suggestions.forEach(node.putArray("suggestions")::add);
            if (error != null) node.put("error", error);
            return node;
        }

        private static List<String> ids(List<ArticleClaim> claims) {
            return claims.stream().map(ArticleClaim::claimId).toList();
        }
    }

    /** 读取类路径提示词；缺失或不可读属于打包错误，直接失败，不静默降级。 */
    private static String resource(String path) {
        try (InputStream stream = ArticleQualityReviewService.class.getResourceAsStream(path)) {
            if (stream == null) throw new IllegalStateException("缺少提示词资源 " + path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("提示词资源不可读 " + path, e);
        }
    }
}
