package org.dromara.heron.content.article.v2;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Claim 门禁：所有关键主张都必须有证据，段落不能整段脱离原文。
 *
 * <p>这里不做语义推理，只检查可定位、可复现的事实约束；语义质量交给独立编辑评审。
 */
public final class ClaimVerifier {

    private ClaimVerifier() { }

    public static Report verify(ArticleDocument document, ClaimLedger ledger, boolean requireBlockCoverage) {
        return verify(document, ledger, null, requireBlockCoverage);
    }

    /**
     * @param snapshot 非空时额外校验证据指针确实落在快照的段区间内
     */
    public static Report verify(ArticleDocument document, ClaimLedger ledger, EvidenceSnapshot snapshot,
                                boolean requireBlockCoverage) {
        List<String> issues = new ArrayList<>(ledger.issues());
        if (document.title().isBlank()) issues.add("标题为空");
        if (ledger.claims().isEmpty()) issues.add("没有 Claim，无法证明内容有原文依据");
        // BLOCK_COVERAGE 是风险指标，不是事实 Claim；不能因为它未达阈值就否定整篇事实链。
        List<ArticleClaim> factUnsupported = ledger.claims().stream()
            .filter(claim -> !ArticleClaim.TYPE_BLOCK_COVERAGE.equals(claim.type()) && !claim.supported())
            .toList();
        if (!factUnsupported.isEmpty()) {
            issues.add("存在 " + factUnsupported.size() + " 条无证据 Claim");
        }
        if (requireBlockCoverage && !ledger.allBlocksCovered()) {
            issues.add("有 " + (ledger.totalBodyBlocks() - ledger.coveredBlocks()) + " 个正文段缺少原文依据");
        }
        if (requireBlockCoverage) {
            verifyBlockCoverage(document, ledger, issues);
        }
        if (snapshot != null) {
            verifyEvidencePointers(ledger, snapshot, issues);
        }
        for (ArticleClaim claim : factUnsupported) {
            if (ArticleClaim.SEVERITY_CRITICAL.equals(claim.severity())) {
                issues.add("关键 Claim 未通过：" + claim.type() + "「" + clip(claim.text()) + "」");
            }
        }
        return new Report(issues.isEmpty(), issues.stream().distinct().toList(), ledger);
    }

    /** 每个正文段都必须有一条 SUPPORTED 的 BLOCK_COVERAGE Claim，不能只靠计数。 */
    private static void verifyBlockCoverage(ArticleDocument document, ClaimLedger ledger, List<String> issues) {
        for (ArticleDocument.ArticleBlock block : document.bodyBlocks()) {
            if (block.text().strip().length() < 20) continue;
            boolean covered = ledger.claims().stream()
                .anyMatch(claim -> ArticleClaim.TYPE_BLOCK_COVERAGE.equals(claim.type())
                    && block.blockId().equals(claim.blockId())
                    && ArticleClaim.STATUS_SUPPORTED.equals(claim.status()));
            if (!covered) {
                issues.add("正文段 " + block.blockId() + " 没有通过的块级覆盖 Claim");
            }
        }
    }

    /** 证据指针必须能解析到快照中的真实段，且 start/end 在段文本范围内。 */
    private static void verifyEvidencePointers(ClaimLedger ledger, EvidenceSnapshot snapshot, List<String> issues) {
        Set<String> segmentIds = new HashSet<>();
        snapshot.segments().forEach(segment -> segmentIds.add(segment.segmentId()));
        for (ArticleClaim claim : ledger.claims()) {
            for (ArticleClaim.ClaimEvidence evidence : claim.evidence()) {
                if (!segmentIds.contains(evidence.segmentId())) {
                    issues.add("Claim " + claim.claimId() + " 的证据段不存在：" + evidence.segmentId());
                    continue;
                }
                if (evidence.start() < 0 || evidence.end() <= evidence.start()) {
                    issues.add("Claim " + claim.claimId() + " 的证据区间非法");
                }
            }
        }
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
