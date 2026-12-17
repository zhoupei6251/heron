package org.dromara.heron.domain.creative;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/** 片级视觉方向，不绑定题材或线级皮肤。 */
public record VisualBible(String artDirection, List<String> visualMotifs, String palette, String typography,
                             String materials, String lighting, String camera, String motion, String layout,
                             String continuityRules, List<World> worlds, List<String> recipeRefs,
                             List<Motif> motifs,
                             @JsonInclude(JsonInclude.Include.NON_NULL) DirectionChoice directionChoice) {
    public VisualBible {
        visualMotifs = visualMotifs == null ? List.of() : List.copyOf(visualMotifs);
        worlds = worlds == null ? List.of() : List.copyOf(worlds);
        recipeRefs = recipeRefs == null ? List.of() : List.copyOf(recipeRefs);
        // 旧冻结产物没有 motifs 字段，读回为空；空表示不启用母题规则。
        motifs = motifs == null ? List.of() : List.copyOf(motifs);
    }

    /** 兼容旧冻结产物与既有调用点：没有方向择优记录。 */
    public VisualBible(String artDirection, List<String> visualMotifs, String palette, String typography,
                       String materials, String lighting, String camera, String motion, String layout,
                       String continuityRules, List<World> worlds, List<String> recipeRefs, List<Motif> motifs) {
        this(artDirection, visualMotifs, palette, typography, materials, lighting, camera, motion, layout,
            continuityRules, worlds, recipeRefs, motifs, null);
    }

    /** 只替换母题，其余字段原样保留。 */
    public VisualBible withMotifs(List<Motif> replaced) {
        return new VisualBible(artDirection, visualMotifs, palette, typography, materials, lighting, camera, motion,
            layout, continuityRules, worlds, recipeRefs, replaced, directionChoice);
    }

    /** 冻结视觉方向择优结果：选中方向与落选理由随圣经一起持久化。 */
    public VisualBible withDirectionChoice(DirectionChoice choice) {
        return new VisualBible(artDirection, visualMotifs, palette, typography, materials, lighting, camera, motion,
            layout, continuityRules, worlds, recipeRefs, motifs, choice);
    }
}
