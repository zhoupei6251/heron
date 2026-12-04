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

    public List<ArticleClaim> unsupported() {
        return claims.stream().filter(claim -> !claim.supported()).toList();
    }
}
