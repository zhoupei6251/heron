package org.dromara.heron.domain.creative;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/** 叙事节奏独立于镜头；一个叙事拍可以由多镜共同表达。 */
public record CreativeBrief(String hook, String misconception, String revelation, String narrativeStrategy,
                               String visualMetaphor, String endingIdea, int durationMs, List<StoryBeat> storyBeats,
                               String narrationReason,
                               @JsonInclude(JsonInclude.Include.NON_NULL) String storyGrammarId,
                               @JsonInclude(JsonInclude.Include.NON_NULL) String outputProfileId,
                               @JsonInclude(JsonInclude.Include.NON_NULL) HookPlan hookPlan,
                               @JsonInclude(JsonInclude.Include.NON_NULL) List<VisualDirection> visualDirections) {
    public CreativeBrief {
        storyBeats = List.copyOf(storyBeats);
        // 旧冻结产物没有方向候选；读回为空，视觉阶段按旧输入照常执行。
        visualDirections = visualDirections == null ? List.of() : List.copyOf(visualDirections);
    }

    /** 兼容已有 Java 调用点（无方向候选）；不为旧产物补造视觉方向。 */
    public CreativeBrief(String hook, String misconception, String revelation, String narrativeStrategy,
                         String visualMetaphor, String endingIdea, int durationMs, List<StoryBeat> storyBeats,
                         String narrationReason, String storyGrammarId, String outputProfileId, HookPlan hookPlan) {
        this(hook, misconception, revelation, narrativeStrategy, visualMetaphor, endingIdea, durationMs,
            storyBeats, narrationReason, storyGrammarId, outputProfileId, hookPlan, null);
    }

    /** 兼容已有 Java 调用点；不为旧产物补造叙事语法或钩子方案。 */
    public CreativeBrief(String hook, String misconception, String revelation, String narrativeStrategy,
                         String visualMetaphor, String endingIdea, int durationMs, List<StoryBeat> storyBeats,
                         String narrationReason, String storyGrammarId, String outputProfileId) {
        this(hook, misconception, revelation, narrativeStrategy, visualMetaphor, endingIdea, durationMs,
            storyBeats, narrationReason, storyGrammarId, outputProfileId, null, null);
    }

    /** 兼容更早的调用点；旧产物没有叙事语法、输出规格和钩子方案。 */
    public CreativeBrief(String hook, String misconception, String revelation, String narrativeStrategy,
                         String visualMetaphor, String endingIdea, int durationMs, List<StoryBeat> storyBeats,
                         String narrationReason) {
        this(hook, misconception, revelation, narrativeStrategy, visualMetaphor, endingIdea, durationMs,
            storyBeats, narrationReason, null, null, null, null);
    }

    /** 旁白是例外：必须给出理由才算导演申请。 */
    public boolean voiceRequired() {
        return narrationReason != null && !narrationReason.isBlank();
    }
}
