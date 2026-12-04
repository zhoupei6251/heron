package org.dromara.heron.content.article.v2;

import cn.hutool.crypto.digest.DigestUtil;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 把原文归一化并切成带绝对偏移的段。
 *
 * <p>分段只依赖字符和标点；同样的正文与同样的分段版本必然得到同样的段 ID 和偏移，
 * 便于审计、重放和后续按段落高亮。
 */
public final class EvidenceSnapshotFactory {

    /** 分段算法有实质变化时递增，旧快照仍按旧版本解释。 */
    public static final String SEGMENTER_VERSION = "evidence-segmenter/2";
    private static final int MAX_SEGMENT_CHARS = 500;

    private EvidenceSnapshotFactory() { }

    public static EvidenceSnapshot create(String sourceUrl, String sourceText) {
        String normalized = normalizeText(sourceText);
        List<EvidenceSnapshot.EvidenceSegment> segments = segment(normalized);
        String sha = DigestUtil.sha256Hex(normalized.getBytes(StandardCharsets.UTF_8));
        return new EvidenceSnapshot(EvidenceSnapshot.SCHEMA, "ev_" + sha.substring(0, 16),
            sourceUrl, sha, normalized, segments);
    }

    /** 保留可读换行，统一不可见空白；不做 HTML 实体解码，避免改变原始字面。 */
    public static String normalizeText(String value) {
        if (value == null) return "";
        return value.replace("\r\n", "\n").replace('\r', '\n')
            .replace('\u00a0', ' ').replace('\u3000', ' ')
            .replaceAll("[\\t\\x0B\\f]+", " ")
            .replaceAll(" {2,}", " ")
            .replaceAll("\\n{3,}", "\n\n")
            .strip();
    }

    /** 句末标点和换行都是段边界；超长句再按固定长度切分。 */
    static List<EvidenceSnapshot.EvidenceSegment> segment(String text) {
        List<EvidenceSnapshot.EvidenceSegment> result = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            if (!isBoundary(text, i)) continue;
            add(result, text, start, i + 1);
            start = i + 1;
        }
        add(result, text, start, text.length());
        return List.copyOf(result);
    }

    private static void add(List<EvidenceSnapshot.EvidenceSegment> result, String text, int rawStart, int rawEnd) {
        int start = rawStart;
        int end = rawEnd;
        while (start < end && Character.isWhitespace(text.charAt(start))) start++;
        while (end > start && Character.isWhitespace(text.charAt(end - 1))) end--;
        if (start >= end) return;
        int cursor = start;
        while (cursor < end) {
            int next = Math.min(end, cursor + MAX_SEGMENT_CHARS);
            int segmentStart = cursor;
            int segmentEnd = next;
            while (segmentStart < segmentEnd && Character.isWhitespace(text.charAt(segmentStart))) segmentStart++;
            while (segmentEnd > segmentStart && Character.isWhitespace(text.charAt(segmentEnd - 1))) segmentEnd--;
            if (segmentStart < segmentEnd) {
                String value = text.substring(segmentStart, segmentEnd);
                int index = result.size();
                result.add(new EvidenceSnapshot.EvidenceSegment(
                    String.format("seg_%04d", index + 1), index, segmentStart, segmentEnd,
                    value, DigestUtil.sha256Hex(value.getBytes(StandardCharsets.UTF_8))));
            }
            cursor = next;
        }
    }

    private static boolean isBoundary(String text, int index) {
        char ch = text.charAt(index);
        if (ch == '\n' || ch == '。' || ch == '！' || ch == '？' || ch == '!' || ch == '?' || ch == '；' || ch == ';') {
            return true;
        }
        // 英文句号只在后接空白时算句末，避免把 3.5、v2.0 切开。
        return ch == '.' && index + 1 < text.length() && Character.isWhitespace(text.charAt(index + 1));
    }
}
