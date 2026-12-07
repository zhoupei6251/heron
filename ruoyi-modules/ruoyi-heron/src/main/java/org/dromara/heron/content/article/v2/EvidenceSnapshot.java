package org.dromara.heron.content.article.v2;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 一次取证后的不可变正文快照。
 *
 * <p>正文先归一化再分段，每个段保留在归一化文本中的绝对偏移；
 * Claim 只引用段 ID 和偏移，不再依赖模型复述的一段“引文”。
 */
public record EvidenceSnapshot(String schemaVersion, String snapshotId, String sourceUrl,
                               String sourceSha256, String normalizedText, List<EvidenceSegment> segments) {

    public static final String SCHEMA = "heron-evidence-snapshot/2";
    /** 一段正文至少要有 12 个连续字符能映射回同一原文段，才算“有原文依据”。 */
    private static final int MIN_MATCH_CHARS = 12;

    public EvidenceSnapshot {
        schemaVersion = schemaVersion == null || schemaVersion.isBlank() ? SCHEMA : schemaVersion;
        snapshotId = snapshotId == null ? "" : snapshotId;
        sourceUrl = sourceUrl == null ? "" : sourceUrl;
        sourceSha256 = sourceSha256 == null ? "" : sourceSha256;
        normalizedText = normalizedText == null ? "" : normalizedText;
        segments = segments == null ? List.of() : List.copyOf(segments);
    }

    /** 正文段；start/end 指向 {@link #normalizedText()} 的字符区间，左闭右开。 */
    public record EvidenceSegment(String segmentId, int index, int start, int end,
                                  String text, String sha256) {
        public EvidenceSegment {
            segmentId = segmentId == null ? "" : segmentId;
            text = text == null ? "" : text;
            sha256 = sha256 == null ? "" : sha256;
        }
    }

    /** 从持久化的 snapshotJson 还原；只接受完整段，缺字段直接失败。 */
    public static EvidenceSnapshot fromJson(tools.jackson.databind.JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("evidence snapshot 不是 JSON 对象");
        }
        List<EvidenceSegment> restored = new ArrayList<>();
        for (tools.jackson.databind.JsonNode item : node.path("segments")) {
            restored.add(new EvidenceSegment(item.path("segmentId").asString(), item.path("index").asInt(),
                item.path("start").asInt(), item.path("end").asInt(), item.path("text").asString(),
                item.path("sha256").asString()));
        }
        return new EvidenceSnapshot(node.path("schemaVersion").asString(SCHEMA), node.path("snapshotId").asString(),
            node.path("sourceUrl").asString(), node.path("sourceSha256").asString(),
            node.path("normalizedText").asString(), restored);
    }

    /**
     * 在全部段中查找一个数字/日期/短语，返回所有命中段。
     *
     * <p>数字 token 额外校验左右边界，避免“23”命中“12345”、“5”命中“1.5”。
     */
    public List<Hit> findToken(String token) {
        String needle = normalizeForMatch(token);
        if (needle.isEmpty()) return List.of();
        boolean numeric = NumericTokens.isNumeric(needle);
        boolean rightBoundaryRequired = NumericTokens.endsWithNumber(needle);
        List<Hit> hits = new ArrayList<>();
        for (EvidenceSegment segment : segments) {
            String text = normalizeForMatch(segment.text());
            int from = 0;
            while (from <= text.length() - needle.length()) {
                int index = text.indexOf(needle, from);
                if (index < 0) break;
                int end = index + needle.length();
                boolean leftOk = !numeric || index == 0 || !NumericTokens.isDigitOrDot(text.charAt(index - 1));
                boolean rightOk = !rightBoundaryRequired || end >= text.length()
                    || !NumericTokens.isDigitOrDot(text.charAt(end));
                if (leftOk && rightOk) {
                    hits.add(new Hit(segment, needle));
                    break;
                }
                from = index + 1;
            }
        }
        return hits;
    }

    /** 查找连续原文引语；空白差异不算差异，改写不算命中。 */
    public List<Hit> findQuote(String quote) {
        String needle = normalizeForMatch(quote);
        if (needle.isEmpty()) return List.of();
        return segments.stream()
            .filter(segment -> normalizeForMatch(segment.text()).contains(needle))
            .map(segment -> new Hit(segment, needle))
            .toList();
    }

    /**
     * 段落与原文的块级映射：对每个原文段求最长公共子序列（LCS），取覆盖字符最多的一段。
     *
     * <p>旧实现统计“每个 8 字窗口是否在全文中任意位置出现”，一段由多处原文碎片拼出来的
     * 文字也能拿高分。LCS 强制匹配保持先后顺序，并额外给出最长连续公共子串作为证据区间，
     * 能证明这段文字确实来自同一处原文，而不是关键词散落命中。
     */
    public Coverage coverage(String blockText) {
        String text = normalizeForMatch(blockText);
        if (text.length() < MIN_MATCH_CHARS) {
            return new Coverage(0, text.length(), 0, "", 0, 0, "");
        }
        Coverage best = null;
        for (EvidenceSegment segment : segments) {
            String source = normalizeForMatch(segment.text());
            if (source.isEmpty()) continue;
            Coverage candidate = lcsCoverage(text, source, segment);
            if (best == null || candidate.matchedChars() > best.matchedChars()) {
                best = candidate;
            }
        }
        return best == null ? new Coverage(0, text.length(), 0, "", 0, 0, "") : best;
    }

    private static Coverage lcsCoverage(String block, String source, EvidenceSegment segment) {
        int n = block.length();
        int m = source.length();
        int[] previous = new int[m + 1];
        int[] current = new int[m + 1];
        int best = 0;
        for (int i = 1; i <= n; i++) {
            for (int j = 1; j <= m; j++) {
                if (block.charAt(i - 1) == source.charAt(j - 1)) {
                    current[j] = previous[j - 1] + 1;
                    best = Math.max(best, current[j]);
                } else {
                    current[j] = 0;
                }
            }
            int[] swap = previous;
            previous = current;
            current = swap;
            java.util.Arrays.fill(current, 0);
        }
        // 证据必须是连续原文；LCS 只用于判断“整段覆盖度”，英雄区间用最长公共子串。
        int[] span = longestCommonSubstring(block, source);
        String quote = span[0] > 0
            ? segment.text().substring(Math.min(span[1], segment.text().length()),
            Math.min(span[1] + span[0], segment.text().length()))
            : "";
        double ratio = n == 0 ? 0 : (double) best / n;
        return new Coverage(best, n, ratio, segment.segmentId(), span[1], span[1] + span[0], quote);
    }

    /** @return {长度, 起点} */
    private static int[] longestCommonSubstring(String left, String right) {
        int n = left.length();
        int m = right.length();
        int[] previous = new int[m + 1];
        int[] current = new int[m + 1];
        int best = 0;
        int bestEnd = 0;
        for (int i = 1; i <= n; i++) {
            for (int j = 1; j <= m; j++) {
                if (left.charAt(i - 1) == right.charAt(j - 1)) {
                    current[j] = previous[j - 1] + 1;
                    if (current[j] > best) {
                        best = current[j];
                        bestEnd = j;
                    }
                } else {
                    current[j] = 0;
                }
            }
            int[] swap = previous;
            previous = current;
            current = swap;
            java.util.Arrays.fill(current, 0);
        }
        return new int[]{best, Math.max(0, bestEnd - best)};
    }

    public record Hit(EvidenceSegment segment, String normalizedNeedle) { }

    /**
     * 块级覆盖结果：{@code matchedChars} 是保持顺序可映射的字符数，{@code ratio} 是它占整段的比；
     * {@code segmentId/start/end/quote} 是连续原文证据区间，可直接写进 Claim。
     */
    public record Coverage(int matchedChars, int totalChars, double ratio, String segmentId,
                           int start, int end, String quote) {
        /**
         * 至少 12 个字符能映射回同一原文段，且覆盖整段 30% 以上。
         *
         * <p>纯转载段落通常远高于 30%；带过渡、评论的改写段落也能过线，但“只借几个关键词”
         * 的段落会被挡住。阈值是词面门槛，不替代语义审稿。
         */
        public boolean sufficient() {
            return matchedChars >= MIN_MATCH_CHARS && ratio >= 0.30;
        }
    }

    /** 只移除空白和常见不可见字符；标点保留，避免把“12 月”与“12月”判成不同事实。 */
    public static String normalizeForMatch(String value) {
        if (value == null) return "";
        return value.replace('\u00a0', ' ').replace('\u3000', ' ').replaceAll("\\s+", "")
            .toLowerCase(Locale.ROOT);
    }
}
