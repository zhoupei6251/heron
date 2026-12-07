package org.dromara.heron.content.article.v2;

import java.util.List;

/** 一篇文章的全部 Claim 和覆盖统计；不可变，供门禁、审计和前端读取。 */
public record ClaimLedger(String schemaVersion, List<ArticleClaim> claims, List<String> issues,
                          int supportedClaims, int unsupportedClaims, int coveredBlocks, int totalBodyBlocks) {

    public static final String SCHEMA = "heron-claim-ledger/2";

    public ClaimLedger {
        schemaVersion = schemaVersion == null || schemaVersion.isBlank() ? SCHEMA : schemaVersion;
        claims = claims == null ? List.of() : List.copyOf(claims);
        issues = issues == null ? List.of() : List.copyOf(issues);
    }

    public boolean hasUnsupported() {
        return unsupportedClaims > 0;
    }

    public boolean allBlocksCovered() {
        return coveredBlocks == totalBodyBlocks;
    }

    /** 从 claimsJson 还原；证据与状态原样保留，供组装阶段复核而不重新调用模型。 */
    public static ClaimLedger fromJson(tools.jackson.databind.JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("claim ledger 不是 JSON 对象");
        }
        List<ArticleClaim> restored = new java.util.ArrayList<>();
        for (tools.jackson.databind.JsonNode item : node.path("claims")) {
            List<ArticleClaim.ClaimEvidence> evidence = new java.util.ArrayList<>();
            for (tools.jackson.databind.JsonNode hit : item.path("evidence")) {
                evidence.add(new ArticleClaim.ClaimEvidence(hit.path("segmentId").asString(),
                    hit.path("start").asInt(), hit.path("end").asInt(), hit.path("quote").asString(),
                    hit.path("relation").asString("SUPPORTS")));
            }
            restored.add(new ArticleClaim(item.path("claimId").asString(), item.path("blockId").asString(),
                item.path("type").asString(), item.path("text").asString(), item.path("severity").asString(),
                item.path("status").asString(), evidence, item.path("issue").asString()));
        }
        List<String> issues = new java.util.ArrayList<>();
        node.path("issues").forEach(issue -> issues.add(issue.asString()));
        return new ClaimLedger(node.path("schemaVersion").asString(SCHEMA), restored, issues,
            node.path("supportedClaims").asInt(), node.path("unsupportedClaims").asInt(),
            node.path("coveredBlocks").asInt(), node.path("totalBodyBlocks").asInt());
    }

    public List<ArticleClaim> unsupported() {
        return claims.stream().filter(claim -> !claim.supported()).toList();
    }
}
