package org.dromara.heron.content.article.v2;

import java.util.ArrayList;
import java.util.List;

/**
 * Claim 门禁：所有关键主张都必须有证据，段落不能整段脱离原文。
 *
 * <p>这里不做语义推理，只检查可定位、可复现的事实约束；语义质量交给独立编辑评审。
 */
public final class ClaimVerifier {

    private ClaimVerifier() { }

    public static Report verify(ArticleDocument document, ClaimLedger ledger, boolean requireBlockCoverage) {
        List<String> issues = new ArrayList<>(ledger.issues());
        if (document.title().isBlank()) issues.add("标题为空");
        if (ledger.claims().isEmpty()) issues.add("没有 Claim，无法证明内容有原文依据");
        if (ledger.unsupportedClaims() > 0) {
            issues.add("存在 " + ledger.unsupportedClaims() + " 条无证据 Claim");
        }
        if (requireBlockCoverage && !ledger.allBlocksCovered()) {
            issues.add("有 " + (ledger.totalBodyBlocks() - ledger.coveredBlocks()) + " 个正文段缺少原文依据");
        }
        for (ArticleClaim claim : ledger.unsupported()) {
            if (ArticleClaim.SEVERITY_CRITICAL.equals(claim.severity())) {
                issues.add("关键 Claim 未通过：" + claim.type() + "「" + clip(claim.text()) + "」");
            }
        }
        return new Report(issues.isEmpty(), issues.stream().distinct().toList(), ledger);
    }

    private static String clip(String value) {
        if (value == null) return "";
        return value.length() <= 80 ? value : value.substring(0, 80) + "…";
    }

    public record Report(boolean pass, List<String> issues, ClaimLedger ledger) {
        public Report {
            issues = issues == null ? List.of() : List.copyOf(issues);
        }
    }
}
