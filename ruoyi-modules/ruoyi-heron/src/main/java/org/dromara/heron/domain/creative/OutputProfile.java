package org.dromara.heron.domain.creative;

import java.util.Map;

/**
 * 输出规格：交付比例、帧率与时长档的登记表。导演只能选 {@code enabled=true} 的档位；
 * 已登记但未启用的规格（横屏）直接拒绝，等渲染链路真的支持后再打开开关，契约不用改。
 */
public record OutputProfile(String profileId, int width, int height, int fps, int minDurationMs,
                            int maxDurationMs, boolean enabled) {
    public static final OutputProfile VERTICAL_60_90S =
        new OutputProfile("vertical-60-90s", 1080, 1920, 30, 60_000, 90_000, true);
    public static final OutputProfile LANDSCAPE_16_9 =
        new OutputProfile("landscape-16-9", 1920, 1080, 30, 60_000, 90_000, false);
    public static final Map<String, OutputProfile> REGISTRY = Map.of(
        VERTICAL_60_90S.profileId(), VERTICAL_60_90S, LANDSCAPE_16_9.profileId(), LANDSCAPE_16_9);
}
