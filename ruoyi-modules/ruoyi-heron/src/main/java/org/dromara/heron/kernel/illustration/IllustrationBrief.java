package org.dromara.heron.kernel.illustration;

import java.util.List;

/**
 * 一张插画的生成简报：只描述要表达的结构与语义，不包含直接写进画面的文字。
 *
 * @param styleCard     风格卡 id
 * @param anchor        画面锚点（主体是什么）
 * @param structureType 结构类型（如对比、因果、流程）
 * @param metaphor      隐喻说明
 * @param elements      画面元素列表，允许为 null（规范化为空列表）
 * @param labels        标注词列表，只用于告知语义，不渲染成画面文字；允许为 null（规范化为空列表）
 * @param seed          随机种子，可空
 */
public record IllustrationBrief(String styleCard, String anchor, String structureType, String metaphor,
                                List<String> elements, List<String> labels, Long seed) {

    public IllustrationBrief {
        elements = elements == null ? List.of() : List.copyOf(elements);
        labels = labels == null ? List.of() : List.copyOf(labels);
    }
}
