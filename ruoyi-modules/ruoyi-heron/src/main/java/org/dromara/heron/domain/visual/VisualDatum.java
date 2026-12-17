package org.dromara.heron.domain.visual;

/**
 * 视觉规格里的单项数据（图表 series、步骤节点、时间轴节点、对比项等）。
 *
 * @param key   数据项稳定键（展示与日志定位）
 * @param label 展示标签
 * @param value 数值或文本值
 * @param unit  单位
 * @param ref   引用键（claim id / fact id / evidence id），结构化视觉强制绑定
 */
public record VisualDatum(String key, String label, String value, String unit, String ref) {

    /** null 字段统一归一为空字符串，避免后续判空分叉。 */
    public VisualDatum {
        key = key == null ? "" : key;
        label = label == null ? "" : label;
        value = value == null ? "" : value;
        unit = unit == null ? "" : unit;
        ref = ref == null ? "" : ref;
    }
}
