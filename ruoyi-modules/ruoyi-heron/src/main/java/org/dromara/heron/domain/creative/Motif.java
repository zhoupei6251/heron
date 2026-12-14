package org.dromara.heron.domain.creative;

import java.util.List;

/**
 * 跨镜重复出现的视觉母题：画法固定，只有状态在镜头间变化。
 *
 * @param id      母题标识，分镜的 {@code motifRefs} 引用它
 * @param name    母题名
 * @param drawing 固定画法：形状、材质、比例，不随镜头改变
 * @param states  有序状态（如 悬念→机制），每镜演出其中相邻一段
 * @param seed    固定几何的随机种子；同一母题跨镜复用，保证每次画出来是同一副骨架
 * @param geometry 可查询的几何约束（基线、纵横比、关键锚点），用于跨镜对位
 */
public record Motif(String id, String name, String drawing, List<String> states, Long seed, String geometry) {
    public Motif {
        states = states == null ? List.of() : List.copyOf(states);
    }

    /** 兼容旧冻结产物：没有 seed/geometry 时按文本画法执行。 */
    public Motif(String id, String name, String drawing, List<String> states) {
        this(id, name, drawing, states, null, null);
    }
}
