package org.dromara.heron.domain.visual;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 程序化绘图规格（P3 共享契约）：模型/规划只填这些字段，不写自由 SVG/HTML。
 *
 * <p>{@code kind}/{@code theme}/{@code aspect}/{@code title} 保留原值，
 * 是否合法由 {@code kernel.visual.VisualSpecs#validate} 判定。</p>
 *
 * @param kind     视觉类型闭集编码
 * @param theme    主题/风格卡 id
 * @param aspect   画幅（16:9 / 4:3 / 1:1 / 9:16）
 * @param title    标题
 * @param subtitle 副标题，null 归一为 ""
 * @param data     数据项，null 归一为空列表并做防御拷贝
 * @param seed     随机种子，用于确定性的布局变化
 */
public record VisualSpec(String kind, String theme, String aspect, String title, String subtitle,
                         List<VisualDatum> data, long seed) {

    /** null 副标题归一为空串；data 为 null 时归一为空列表，否则拷贝为不可变列表。 */
    public VisualSpec {
        subtitle = subtitle == null ? "" : subtitle;
        data = data == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(data));
    }
}
