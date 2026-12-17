package org.dromara.heron.article.claim;

import cn.hutool.crypto.digest.DigestUtil;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;

/**
 * Claim 编译入口：旧 article JSON → 文档结构 → 证据快照 → Claim → 确定性门禁。
 *
 * <p>编译过程不调用模型，可重复执行；模型生成的内容只作为输入，不能影响证据和门禁本身。
 */
public final class ArticleClaimCompiler {

    public static final String REPORT_SCHEMA = "heron-article-claim-report";
    /** 编译/审计规则版本；阶段缓存凭据的一部分。 */
    public static final String VERSION = "article-claim-compiler";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public Compiled compile(String sourceUrl, String sourceText, JsonNode legacyArticle, JsonNode plan) {
        return compile(sourceUrl, sourceText, legacyArticle, plan, ArticleClaimGate.Options.defaults());
    }

    public Compiled compile(String sourceUrl, String sourceText, JsonNode legacyArticle, JsonNode plan,
                            ArticleClaimGate.Options options) {
        ArticleDocument document = ArticleDocument.fromLegacy(legacyArticle);
        EvidenceSnapshot snapshot = EvidenceSnapshotFactory.create(sourceUrl, sourceText);
        ClaimLedger ledger = ClaimExtractor.extract(document, snapshot);
        ArticleClaimGate.Report gate = new ArticleClaimGate().evaluate(document, snapshot, ledger, plan, options);
        return new Compiled(document, snapshot, ledger, gate);
    }

    public record Compiled(ArticleDocument document, EvidenceSnapshot snapshot,
                           ClaimLedger ledger, ArticleClaimGate.Report gate) {

        /** 从持久化的 document/snapshot/claims/audit 还原，不重新调用模型。 */
        public static Compiled restore(ArticleDocument document, tools.jackson.databind.JsonNode snapshotJson,
                                       tools.jackson.databind.JsonNode claimsJson,
                                       tools.jackson.databind.JsonNode auditJson) {
            return new Compiled(document, EvidenceSnapshot.fromJson(snapshotJson),
                ClaimLedger.fromJson(claimsJson), ArticleClaimGate.Report.fromJson(auditJson));
        }

        public boolean pass() {
            return gate.pass();
        }

        public String documentSha256() {
            return DigestUtil.sha256Hex(document.canonicalJson().getBytes(StandardCharsets.UTF_8));
        }

        public ObjectNode snapshotJson() {
            ObjectNode root = JSON.createObjectNode();
            root.put("schemaVersion", snapshot.schemaVersion());
            root.put("snapshotId", snapshot.snapshotId());
            root.put("sourceUrl", snapshot.sourceUrl());
            root.put("sourceSha256", snapshot.sourceSha256());
            root.put("normalizedText", snapshot.normalizedText());
            ArrayNode segments = root.putArray("segments");
            for (EvidenceSnapshot.EvidenceSegment segment : snapshot.segments()) {
                segments.addObject().put("segmentId", segment.segmentId()).put("index", segment.index())
                    .put("start", segment.start()).put("end", segment.end())
                    .put("text", segment.text()).put("sha256", segment.sha256());
            }
            return root;
        }

        public ObjectNode claimsJson() {
            ObjectNode root = JSON.createObjectNode();
            root.put("schemaVersion", ledger.schemaVersion());
            root.put("supportedClaims", ledger.supportedClaims());
            root.put("unsupportedClaims", ledger.unsupportedClaims());
            root.put("coveredBlocks", ledger.coveredBlocks());
            root.put("totalBodyBlocks", ledger.totalBodyBlocks());
            ArrayNode claims = root.putArray("claims");
            for (ArticleClaim claim : ledger.claims()) {
                ObjectNode node = claims.addObject();
                node.put("claimId", claim.claimId()).put("blockId", claim.blockId())
                    .put("type", claim.type()).put("text", claim.text())
                    .put("severity", claim.severity()).put("status", claim.status());
                if (!claim.issue().isBlank()) node.put("issue", claim.issue());
                ArrayNode evidence = node.putArray("evidence");
                for (ArticleClaim.ClaimEvidence item : claim.evidence()) {
                    evidence.addObject().put("segmentId", item.segmentId()).put("start", item.start())
                        .put("end", item.end()).put("quote", item.quote()).put("relation", item.relation());
                }
            }
            ArrayNode issues = root.putArray("issues");
            ledger.issues().forEach(issues::add);
            return root;
        }

        /** 进入 quality-report.json 的轻量摘要；完整快照与 Claim 由审计表/对象存储保存。 */
        public ObjectNode qualitySummary() {
            ObjectNode root = JSON.createObjectNode();
            root.put("schema", REPORT_SCHEMA);
            root.put("pass", pass());
            root.put("snapshotId", snapshot.snapshotId());
            root.put("sourceSha256", snapshot.sourceSha256());
            root.put("documentSha256", documentSha256());
            root.put("supportedClaims", ledger.supportedClaims());
            root.put("unsupportedClaims", ledger.unsupportedClaims());
            root.put("coveredBlocks", ledger.coveredBlocks());
            root.put("totalBodyBlocks", ledger.totalBodyBlocks());
            root.put("summary", gate.summary());
            ArrayNode checks = root.putArray("checks");
            for (ArticleClaimGate.Check check : gate.checks()) {
                checks.addObject().put("id", check.id()).put("pass", check.pass()).put("detail", check.detail());
            }
            ArrayNode issues = root.putArray("issues");
            gate.issues().forEach(issues::add);
            return root;
        }

        public ObjectNode auditJson() {
            ObjectNode root = JSON.createObjectNode();
            root.put("schema", REPORT_SCHEMA);
            root.put("pass", pass());
            root.put("title", document.title());
            root.put("sourceUrl", snapshot.sourceUrl());
            root.put("sourceSha256", snapshot.sourceSha256());
            root.put("snapshotId", snapshot.snapshotId());
            root.put("documentSha256", documentSha256());
            root.put("supportedClaims", ledger.supportedClaims());
            root.put("unsupportedClaims", ledger.unsupportedClaims());
            root.put("coveredBlocks", ledger.coveredBlocks());
            root.put("totalBodyBlocks", ledger.totalBodyBlocks());
            root.set("document", JSON.valueToTree(document));
            root.set("claims", claimsJson());
            ArrayNode checks = root.putArray("checks");
            for (ArticleClaimGate.Check check : gate.checks()) {
                checks.addObject().put("id", check.id()).put("pass", check.pass()).put("detail", check.detail());
            }
            ArrayNode issues = root.putArray("issues");
            gate.issues().forEach(issues::add);
            ArrayNode slopHits = root.putArray("slopHits");
            for (ArticleClaimGate.SlopHit hit : gate.slopHits()) {
                slopHits.addObject().put("paragraph", hit.paragraph())
                    .put("matched", hit.matched()).put("pattern", hit.pattern());
            }
            return root;
        }
    }
}
