package org.dromara.heron.content.article.v2;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从 ArticleDocument 抽取可核验主张，并把它们绑定到原文段。
 *
 * <p>数字、日期和引语由代码抽取，模型不参与“要核验哪些内容”的决定；
 * 这样模型无法通过少写 Claim 来绕开事实门禁。
 */
public final class ClaimExtractor {

    /** 只抽带数字的 token；中文数词不强行解释，避免把“两款”误判成精确数字。 */
    private static final Pattern NUMBER = Pattern.compile(
        "\\d{1,4}(?:\\.\\d+)?(?:%|％|万|亿|元|块|天|年|月|日|号|小时|分钟|秒|个|次|款|台|人|岁|GB|MB|TB)?");
    private static final Pattern QUOTE = Pattern.compile("“([^”\\n]{4,120})”");
    private static final Set<String> DATE_UNITS = Set.of("年", "月", "日", "号");

    private ClaimExtractor() { }

    public static ClaimLedger extract(ArticleDocument document, EvidenceSnapshot snapshot) {
        List<ArticleClaim> claims = new ArrayList<>();
        List<String> issues = new ArrayList<>();
        int supported = 0;
        int unsupported = 0;
        int coveredBlocks = 0;
        var body = document.bodyBlocks();
        int sequence = 0;

        // 标题单独成组：标题里的数字/日期必须能被正文之外的原文直接支持。
        for (String token : tokens(document.title())) {
            sequence++;
            ArticleClaim claim = claim("clm_title_" + sequence, "title", token, snapshot, true);
            claims.add(claim);
            if (claim.supported()) supported++; else { unsupported++; issues.add(claim.issue()); }
        }
        for (String quote : quotes(document.title())) {
            sequence++;
            ArticleClaim claim = quoteClaim("clm_title_q_" + sequence, "title", quote, snapshot);
            claims.add(claim);
            if (claim.supported()) supported++; else { unsupported++; issues.add(claim.issue()); }
        }

        for (int i = 0; i < body.size(); i++) {
            ArticleDocument.ArticleBlock block = body.get(i);
            int paragraph = i + 1;
            Set<String> seen = new LinkedHashSet<>();
            for (String token : tokens(block.text())) {
                if (!seen.add(token)) continue;
                sequence++;
                ArticleClaim claim = claim("clm_p" + paragraph + "_" + sequence, block.blockId(), token, snapshot, false);
                claims.add(claim);
                if (claim.supported()) supported++;
                else { unsupported++; issues.add("第 " + paragraph + " 段：" + claim.issue()); }
            }
            for (String quote : quotes(block.text())) {
                if (!seen.add(quote)) continue;
                sequence++;
                ArticleClaim claim = quoteClaim("clm_p" + paragraph + "_q_" + sequence, block.blockId(), quote, snapshot);
                claims.add(claim);
                if (claim.supported()) supported++;
                else { unsupported++; issues.add("第 " + paragraph + " 段：" + claim.issue()); }
            }

            // 没有数字/引语的段落也要检查“整段是否有原文依据”，否则模型可以写纯评论逃过 Claim 抽取。
            if (block.text().strip().length() >= 20) {
                EvidenceSnapshot.Coverage coverage = snapshot.coverage(block.text());
                sequence++;
                String claimId = "clm_p" + paragraph + "_cov_" + sequence;
                if (coverage.sufficient()) {
                    coveredBlocks++;
                    claims.add(ArticleClaim.supported(claimId, block.blockId(), ArticleClaim.TYPE_BLOCK_COVERAGE,
                        "coverage=" + String.format(java.util.Locale.ROOT, "%.3f", coverage.ratio()),
                        ArticleClaim.SEVERITY_NORMAL, List.of()));
                } else {
                    claims.add(ArticleClaim.unsupported(claimId, block.blockId(), ArticleClaim.TYPE_BLOCK_COVERAGE,
                        "coverage=" + String.format(java.util.Locale.ROOT, "%.3f", coverage.ratio()),
                        ArticleClaim.SEVERITY_CRITICAL,
                        "段落没有足够的原文词面依据（命中 " + coverage.matchedWindows() + "/" + coverage.totalWindows() + " 个窗口）"));
                    unsupported++;
                    issues.add("第 " + paragraph + " 段缺少原文依据：命中 " + coverage.matchedWindows()
                        + "/" + coverage.totalWindows() + " 个连续 8 字窗口");
                }
            } else {
                coveredBlocks++;
            }
        }
        if (claims.isEmpty()) {
            issues.add("全文没有抽取到任何可核验 Claim");
        }
        return new ClaimLedger(ClaimLedger.SCHEMA, claims, issues, supported, unsupported, coveredBlocks, body.size());
    }

    private static ArticleClaim claim(String claimId, String blockId, String token,
                                      EvidenceSnapshot snapshot, boolean title) {
        List<ArticleClaim.ClaimEvidence> evidence = snapshot.findToken(token).stream().limit(3)
            .map(hit -> new ArticleClaim.ClaimEvidence(hit.segment().segmentId(), hit.segment().start(),
                hit.segment().end(), clip(hit.segment().text()), "SUPPORTS"))
            .toList();
        String type = isDate(token) ? ArticleClaim.TYPE_DATE : ArticleClaim.TYPE_NUMBER;
        if (evidence.isEmpty()) {
            String label = title ? "标题" : "正文";
            return ArticleClaim.unsupported(claimId, blockId, type, token, ArticleClaim.SEVERITY_CRITICAL,
                label + "数字/日期「" + token + "」无法在原文中定位");
        }
        return ArticleClaim.supported(claimId, blockId, type, token, ArticleClaim.SEVERITY_CRITICAL, evidence);
    }

    private static ArticleClaim quoteClaim(String claimId, String blockId, String quote, EvidenceSnapshot snapshot) {
        List<ArticleClaim.ClaimEvidence> evidence = snapshot.findQuote(quote).stream().limit(3)
            .map(hit -> new ArticleClaim.ClaimEvidence(hit.segment().segmentId(), hit.segment().start(),
                hit.segment().end(), clip(hit.segment().text()), "SUPPORTS"))
            .toList();
        if (evidence.isEmpty()) {
            return ArticleClaim.unsupported(claimId, blockId, ArticleClaim.TYPE_QUOTE, quote,
                ArticleClaim.SEVERITY_CRITICAL, "引语「" + clip(quote) + "」无法在原文中逐字定位");
        }
        return ArticleClaim.supported(claimId, blockId, ArticleClaim.TYPE_QUOTE, quote,
            ArticleClaim.SEVERITY_CRITICAL, evidence);
    }

    static Set<String> tokens(String text) {
        Set<String> result = new LinkedHashSet<>();
        if (text == null) return result;
        Matcher matcher = NUMBER.matcher(text);
        while (matcher.find()) {
            String token = matcher.group();
            // 纯年份以外的单个数字也保留：价格、比例、数量都可能只写一位。
            if (!token.isBlank()) result.add(token);
        }
        return result;
    }

    static Set<String> quotes(String text) {
        Set<String> result = new LinkedHashSet<>();
        if (text == null) return result;
        Matcher matcher = QUOTE.matcher(text);
        while (matcher.find()) result.add(matcher.group(1).strip());
        return result;
    }

    private static boolean isDate(String token) {
        return DATE_UNITS.stream().anyMatch(token::contains);
    }

    private static String clip(String value) {
        if (value == null) return "";
        String clean = value.strip();
        return clean.length() <= 240 ? clean : clean.substring(0, 240);
    }
}
