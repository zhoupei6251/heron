package org.dromara.heron.domain.creative;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.dromara.heron.domain.visual.VisualSpec;

import java.util.List;
import java.util.Set;

/** 单镜的时间、证据、动作与场景约束。 */
public record ShotPlan(String shotId, int startMs, int endMs, String narrativePurpose, List<String> evidenceRefs,
                          List<String> storyBeatRefs, String caption, String composition, List<VisualAction> actions,
                          String cameraMove, String transitionOut, List<SoundCuePlan> soundCues,
                          List<String> recipeRefs, List<String> assetRefs, String world, CreativeSceneSpec scene,
                          List<String> motifRefs, String visualMethod,
                          @JsonInclude(JsonInclude.Include.NON_NULL) VisualSpec visualSpec) {
    /** 本镜画法：六种讲解画法或停住/回场/合体之一；旧冻结产物没有该字段，保持 null 不判死。 */
    public static final Set<String> VISUAL_METHODS = Set.of(
        "亲自试", "照着句子画", "当场做一遍", "并排比", "摆到一张图上", "只上字", "停住", "回场", "合体");

    /**
     * 画法名归一：错别字、同义写法折回白名单（并排对比 → 并排比、并列比较 → 并排比等）；
     * 无法归一的返回原值，交给硬校验整片退回。
     *
     * @param method 模型给的画法名，可为 null
     * @return 白名单内的画法名；null 或无法归一时原样返回
     */
    public static String normalizeVisualMethod(String method) {
        if (method == null || VISUAL_METHODS.contains(method)) {
            return method;
        }
        String compact = method.replaceAll("[\\s的画法]", "");
        if (compact.contains("并排") || compact.contains("并列") || compact.contains("对比")) {
            return "并排比";
        }
        if (compact.contains("照着句子") || compact.contains("按句子") || compact.contains("照句子")) {
            return "照着句子画";
        }
        if (compact.contains("当场") || compact.contains("做一遍") || compact.contains("演示")) {
            return "当场做一遍";
        }
        if (compact.contains("只上字") || compact.contains("纯文字") || compact.contains("上字")) {
            return "只上字";
        }
        if (compact.contains("停住") || compact.contains("定格") || compact.contains("悬置")) {
            return "停住";
        }
        if (compact.contains("摆到") || compact.contains("一张图")) {
            return "摆到一张图上";
        }
        if (compact.contains("亲自") || compact.contains("尝试")) {
            return "亲自试";
        }
        if (compact.contains("回场")) {
            return "回场";
        }
        if (compact.contains("合体") || compact.contains("合并")) {
            return "合体";
        }
        return method;
    }

    /** 旧 18 参写法（末位画法，无静态视觉资产）保留给既有调用点；visualSpec 取空。 */
    public ShotPlan(String shotId, int startMs, int endMs, String narrativePurpose, List<String> evidenceRefs,
                    List<String> storyBeatRefs, String caption, String composition, List<VisualAction> actions,
                    String cameraMove, String transitionOut, List<SoundCuePlan> soundCues,
                    List<String> recipeRefs, List<String> assetRefs, String world, CreativeSceneSpec scene,
                    List<String> motifRefs, String visualMethod) {
        this(shotId, startMs, endMs, narrativePurpose, evidenceRefs, storyBeatRefs, caption, composition, actions,
            cameraMove, transitionOut, soundCues, recipeRefs, assetRefs, world, scene, motifRefs, visualMethod, null);
    }

    public ShotPlan(String shotId, int startMs, int endMs, String narrativePurpose, List<String> evidenceRefs,
                    List<String> storyBeatRefs, String caption, String composition, List<VisualAction> actions,
                    String cameraMove, String transitionOut, List<SoundCuePlan> soundCues,
                    List<String> recipeRefs, List<String> assetRefs, String world, CreativeSceneSpec scene,
                    List<String> motifRefs) {
        this(shotId, startMs, endMs, narrativePurpose, evidenceRefs, storyBeatRefs, caption, composition, actions,
            cameraMove, transitionOut, soundCues, recipeRefs, assetRefs, world, scene, motifRefs, null, null);
    }

    public ShotPlan(String shotId, int startMs, int endMs, String narrativePurpose, List<String> evidenceRefs,
                    List<String> storyBeatRefs, String caption, String composition, List<VisualAction> actions,
                    String cameraMove, String transitionOut, List<SoundCuePlan> soundCues,
                    List<String> recipeRefs, List<String> assetRefs, String world) {
        this(shotId, startMs, endMs, narrativePurpose, evidenceRefs, storyBeatRefs, caption, composition, actions,
            cameraMove, transitionOut, soundCues, recipeRefs, assetRefs, world, null, List.of(), null, null);
    }

    /** 旧 16 参写法（末位场景，无母题引用）保留给既有调用点；母题引用取空。 */
    public ShotPlan(String shotId, int startMs, int endMs, String narrativePurpose, List<String> evidenceRefs,
                    List<String> storyBeatRefs, String caption, String composition, List<VisualAction> actions,
                    String cameraMove, String transitionOut, List<SoundCuePlan> soundCues,
                    List<String> recipeRefs, List<String> assetRefs, String world, CreativeSceneSpec scene) {
        this(shotId, startMs, endMs, narrativePurpose, evidenceRefs, storyBeatRefs, caption, composition, actions,
            cameraMove, transitionOut, soundCues, recipeRefs, assetRefs, world, scene, List.of(), null, null);
    }

    public ShotPlan {
        evidenceRefs = List.copyOf(evidenceRefs);
        storyBeatRefs = List.copyOf(storyBeatRefs);
        actions = List.copyOf(actions);
        soundCues = List.copyOf(soundCues);
        recipeRefs = List.copyOf(recipeRefs);
        assetRefs = List.copyOf(assetRefs);
        motifRefs = motifRefs == null ? List.of() : List.copyOf(motifRefs);
    }

    /** 只替换声明式场景，其余字段（含母题引用、画法与静态视觉资产）原样保留。 */
    public ShotPlan withScene(CreativeSceneSpec replaced) {
        return new ShotPlan(shotId, startMs, endMs, narrativePurpose, evidenceRefs, storyBeatRefs, caption, composition,
            actions, cameraMove, transitionOut, soundCues, recipeRefs, assetRefs, world, replaced, motifRefs,
            visualMethod, visualSpec);
    }
}
