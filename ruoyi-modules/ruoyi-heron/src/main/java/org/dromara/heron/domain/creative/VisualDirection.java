package org.dromara.heron.domain.creative;

import java.util.List;
import java.util.Map;

/**
 * 导演给出的一个视觉方向候选：视觉母题、色彩世界、参考卡组合、一句话体验弧、证据对应与静态自评。
 *
 * <p>候选由导演一次给 2–3 个、分属不同流派；Java 按 {@code scores} 的 16 项静态自评总分自动择一
 * （10 条审片判据 + 镜头验收单 A1–A6），选中方向与落选理由随视觉圣经冻结为 {@link DirectionChoice}。
 */
public record VisualDirection(String id, String school, String motif, String world, List<String> recipeRefs,
                              String experienceArc, String evidenceFit, Map<String, Integer> scores) {
    public VisualDirection {
        recipeRefs = recipeRefs == null ? List.of() : List.copyOf(recipeRefs);
        scores = scores == null ? Map.of() : Map.copyOf(scores);
    }
}
