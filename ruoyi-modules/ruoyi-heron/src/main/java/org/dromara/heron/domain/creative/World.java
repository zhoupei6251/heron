package org.dromara.heron.domain.creative;

/**
 * 一个色彩世界：色板、光源、材质与情绪四件套。
 *
 * <p>全片共用一个色板时，十几个镜头看起来就是同一张底图在换贴纸；世界层让色彩成段，
 * 观众才感觉得到换场。{@code palette} 按背景、前景、强调三个 {@code #RRGGBB} 给。
 */
public record World(String id, String name, String palette, String lighting, String material, String mood,
                    Long seed) {
    /** 兼容旧冻结产物：没有 seed 时只按色板约束，不改变既有画面。 */
    public World(String id, String name, String palette, String lighting, String material, String mood) {
        this(id, name, palette, lighting, material, mood, null);
    }
}
