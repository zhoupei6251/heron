package org.dromara.heron.domain.creative;

import java.util.List;

/** 测量结果与音乐授权同件冻结；授权范围不可从曲名推断。 */
public record MusicMap(String musicAssetId, String source, String license, String useScope, double bpm,
                          int durationMs, List<MusicSection> sections, List<BeatAnchor> beatAnchors,
                          List<EnergyPoint> energyCurve, Integer meter, List<Integer> barStartsMs) {
    /** 旧冻结产物没有小节字段：meter 为 null、barStarts 为空，退回只有拍点的模式。 */
    public MusicMap(String musicAssetId, String source, String license, String useScope, double bpm,
                    int durationMs, List<MusicSection> sections, List<BeatAnchor> beatAnchors,
                    List<EnergyPoint> energyCurve) {
        this(musicAssetId, source, license, useScope, bpm, durationMs, sections, beatAnchors, energyCurve, null,
            List.of());
    }

    public MusicMap {
        sections = List.copyOf(sections);
        beatAnchors = List.copyOf(beatAnchors);
        energyCurve = List.copyOf(energyCurve);
        barStartsMs = barStartsMs == null ? List.of() : List.copyOf(barStartsMs);
    }
}
