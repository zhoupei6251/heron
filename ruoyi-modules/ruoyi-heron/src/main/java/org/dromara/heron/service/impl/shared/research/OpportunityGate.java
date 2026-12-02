package org.dromara.heron.service.impl.shared.research;

import org.dromara.heron.service.impl.shared.support.NewsDedup;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 选题前硬门禁：先重复、再样本、最后合规；顺序就是可诊断的拒绝优先级。 */
public final class OpportunityGate {

    private static final OpportunityScore.GateResult PASS =
        new OpportunityScore.GateResult(OpportunityScore.Gate.PASS, null);

    private OpportunityGate() {
    }

    /**
     * 以事实自身的观察时间为锚点的便捷入口，主要供测试使用；
     * 生产路径请用四参版本显式传当前时间。
     */
    public static OpportunityScore.GateResult evaluate(OpportunityFacts facts,
                                                       List<OpportunityFacts.Publication> publishedWorks,
                                                       List<String> blocklist) {
        return evaluate(facts, publishedWorks, blocklist, facts.observedAt());
    }

    /**
     * 选题前硬门禁，按固定顺序判定并返回第一个拒绝原因：
     * 对已发布作品重复（去重键相同或标题 bigram 相似度 ≥ 0.8）→ 机会样本不足（仅 opportunity 类型：覆盖率 &lt; 0.6 或点数 &lt; 8）→ 关键词合规风险。
     *
     * @param publishedWorks 已发布作品全集（{@code publish_at} 非空）；可为 null
     * @param blocklist          合规关键词；为 null 或空串的关键词跳过
     * @param reference          评分锚点时间。生产传当前时间。
     * @return PASS；或 BLOCK 并带可直接展示的拒绝原因（duplicate_published / sample_insufficient / compliance_risk）
     */
    public static OpportunityScore.GateResult evaluate(OpportunityFacts facts,
                                                       List<OpportunityFacts.Publication> publishedWorks,
                                                       List<String> blocklist,
                                                       LocalDateTime reference) {
        if (publishedWorks != null) {
            for (OpportunityFacts.Publication publication : publishedWorks) {
                if (publication != null && publication.publishedAt() != null
                    && (sameKey(facts.dedupKey(), publication.dedupKey())
                        || bigramJaccard(facts.normalizedTitle(), publication.title()) >= 0.8)) {
                    return block("duplicate_published: version " + publication.versionId()
                        + "《" + publication.title() + "》");
                }
            }
        }
        if ("opportunity".equals(facts.sourceType())) {
            double coverage = facts.coverage() == null ? 0 : facts.coverage();
            int points = facts.points() == null ? 0 : facts.points();
            int windowPoints = facts.windowPoints() == null ? 0 : facts.windowPoints();
            if (coverage < 0.6 || points < 8) {
                return block("sample_insufficient: coverage=" + coverage
                    + ", points=" + points + "/" + windowPoints);
            }
        }
        if (blocklist != null) {
            String text = (text(facts.label()) + "\n" + text(facts.title())).toLowerCase(Locale.ROOT);
            for (String keyword : blocklist) {
                if (keyword == null || keyword.isBlank()) {
                    continue;
                }
                String trimmed = keyword.strip();
                if (text.contains(trimmed.toLowerCase(Locale.ROOT))) {
                    return block("compliance_risk: keyword=" + trimmed);
                }
            }
        }
        return PASS;
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    static boolean sameKey(String left, String right) {
        return left != null && !left.isBlank() && left.equals(right);
    }

    /** 标题先归一再按 Unicode code point 取 bigram，避免中文被 UTF-16 截断。 */
    // shortcut: bigram 漏掉同义改写，只拦近似重复；要上向量去重时再换。
    static double bigramJaccard(String left, String right) {
        Set<String> a = bigrams(left);
        Set<String> b = bigrams(right);
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        Set<String> intersection = new HashSet<>(a);
        intersection.retainAll(b);
        int union = a.size() + b.size() - intersection.size();
        return union == 0 ? 0 : (double) intersection.size() / union;
    }

    private static Set<String> bigrams(String title) {
        if (title == null || title.isBlank()) {
            return Set.of();
        }
        int[] points = NewsDedup.normalizedTitle(title).codePoints().toArray();
        Set<String> result = new HashSet<>();
        for (int i = 0; i < points.length - 1; i++) {
            result.add(new String(points, i, 2));
        }
        return result;
    }

    private static OpportunityScore.GateResult block(String reason) {
        return new OpportunityScore.GateResult(OpportunityScore.Gate.BLOCK, reason);
    }
}
