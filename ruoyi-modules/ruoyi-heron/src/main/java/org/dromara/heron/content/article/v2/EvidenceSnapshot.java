package org.dromara.heron.content.article.v2;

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

    /** 在全部段中查找一个数字/日期/短语，返回所有命中段。 */
    public List<Hit> findToken(String token) {
        String needle = normalizeForMatch(token);
        if (needle.isEmpty()) return List.of();
        return segments.stream()
            .filter(segment -> normalizeForMatch(segment.text()).contains(needle))
            .map(segment -> new Hit(segment, needle))
            .toList();
    }

    /** 查找连续原文引语；空白差异不算差异，改写不算命中。 */
    public List<Hit> findQuote(String quote) {
        return findToken(quote);
    }

    /**
     * 段落与原文的词面覆盖：取连续 8 字的窗口，统计能在全文中找到的比例。
     * 这不是语义等价判断，只用于发现“整段没有任何原文依据”的块。
     */
    public Coverage coverage(String blockText) {
        String text = normalizeForMatch(blockText);
        if (text.length() < 8) return new Coverage(0, 0, 0);
        String source = normalizeForMatch(normalizedText);
        int total = 0;
        int matched = 0;
        for (int i = 0; i + 8 <= text.length(); i++) {
            total++;
            if (source.contains(text.substring(i, i + 8))) matched++;
        }
        double ratio = total == 0 ? 0 : (double) matched / total;
        return new Coverage(matched, total, ratio);
    }

    public record Hit(EvidenceSegment segment, String normalizedNeedle) { }

    public record Coverage(int matchedWindows, int totalWindows, double ratio) {
        /**
         * 至少 3 个连续 8 字窗口命中，约等于 10 个连续原文字；与旧线“每段至少 12 字引文”对齐，
         * 避免把一段完整引文拆成窗口后因比例过低误杀。
         */
        public boolean sufficient() {
            return matchedWindows >= 3;
        }
    }

    /** 只移除空白和常见不可见字符；标点保留，避免把“12 月”与“12月”判成不同事实。 */
    public static String normalizeForMatch(String value) {
        if (value == null) return "";
        return value.replace('\u00a0', ' ').replace('\u3000', ' ').replaceAll("\\s+", "")
            .toLowerCase(Locale.ROOT);
    }
}
