package org.dromara.heron.domain.creative;

import java.util.List;

/** 讲解模式的讲解稿：先于分镜冻结，配音与字幕都取它的原文。 */
public record VoiceScript(List<VoiceLine> lines) {
    public VoiceScript {
        lines = lines == null ? List.of() : List.copyOf(lines);
    }

    /** 全稿字数（去首尾空白），用于长度预检与时长回灌。 */
    public int totalChars() {
        return lines.stream().mapToInt(line -> line.text() == null ? 0 : line.text().strip().length()).sum();
    }
}
