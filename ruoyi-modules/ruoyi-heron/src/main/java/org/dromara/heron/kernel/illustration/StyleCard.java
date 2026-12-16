package org.dromara.heron.kernel.illustration;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 插画风格卡：描述一种可插拔的出图风格及其机检阈值、标注规则。
 *
 * <p>{@code styleDna} 是给人看的风格 DNA（来自同目录 {@code style.md}）；
 * {@code promptFragments} 按模型族提供提示词片段，键为模型族（如 {@code default}、{@code flux}）。</p>
 *
 * @param id              风格卡唯一标识，等于资源目录名
 * @param version         风格卡版本，参与缓存与溯源
 * @param name            风格卡显示名
 * @param styleDna        风格 DNA 正文
 * @param promptFragments 按模型族给出的提示词片段，至少包含 {@code default}
 * @param thresholds      机检阈值
 * @param labels          标注规则
 */
public record StyleCard(String id, String version, String name, String styleDna,
                        Map<String, String> promptFragments, GateThresholds thresholds, LabelRules labels) {

    public StyleCard {
        promptFragments = promptFragments == null
            ? Map.of()
            : Collections.unmodifiableMap(new LinkedHashMap<>(promptFragments));
    }

    /**
     * 机检阈值。
     *
     * @param minWhiteRatio     近白像素占比下限
     * @param maxWhiteRatio     近白像素占比上限
     * @param minInkRatio       非白像素占比（{@code 1 - whiteRatio}，含彩色像素）下限
     * @param maxInkRatio       非白像素占比（{@code 1 - whiteRatio}，含彩色像素）上限
     * @param maxColorRatio     明显彩色像素占比上限
     * @param maxTitleInkDensity 左上标题区（宽 35%、高 12%）非白占比上限
     */
    public record GateThresholds(double minWhiteRatio, double maxWhiteRatio,
                                 double minInkRatio, double maxInkRatio,
                                 double maxColorRatio, double maxTitleInkDensity) { }

    /**
     * 标注词规则。
     *
     * @param maxLabels        每张图最多标注词数
     * @param maxCharsPerLabel 每个标注词最多字符数
     */
    public record LabelRules(int maxLabels, int maxCharsPerLabel) { }
}
