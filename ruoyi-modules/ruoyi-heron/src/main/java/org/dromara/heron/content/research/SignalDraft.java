package org.dromara.heron.content.research;

import java.math.BigDecimal;

/**
 * 适配器产出的原始信号草稿：落库前不可变。
 *
 * <p>数据集/趋势/知识包不产出热度值：{@code rawValue} 为空表示没有可比较的新闻热度，
 * 阈值与评分只认信号类型、指标键、单位与窗口，不把趋势可信度或数据量级折算成热度。
 *
 * @param signalType  信号类型：HEAT / RANK / DATA / TREND / KNOWLEDGE
 * @param metricKey   原始指标键，例如 heat / rank / 指标 key
 * @param unit        原始指标单位；缺单位不计算速度或加速度
 * @param windowKey   窗口标识，例如 1h / cadence / 比较窗口
 * @param rawValue    原始观测值；非新闻来源为空
 * @param version     信号口径版本
 * @param metadataJson 补充口径（digest、shape、verdict 等），JSON 文本
 */
public record SignalDraft(String signalType, String metricKey, String unit, String windowKey,
                          BigDecimal rawValue, String version, String metadataJson) {

    public SignalDraft {
        signalType = signalType == null ? "" : signalType.strip();
        metricKey = ResearchSupport.blankToNull(metricKey);
        unit = ResearchSupport.blankToNull(unit);
        windowKey = ResearchSupport.blankToNull(windowKey);
        version = ResearchSupport.blankToNull(version);
        metadataJson = ResearchSupport.blankToNull(metadataJson);
    }
}
