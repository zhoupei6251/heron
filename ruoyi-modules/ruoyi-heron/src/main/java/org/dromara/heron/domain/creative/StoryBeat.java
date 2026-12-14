package org.dromara.heron.domain.creative;

import java.util.List;

/**
 * 一个叙事拍。{@code intensity} 是该拍的视觉强度（0 到 1，可空）：悬念、探索、展开、高潮、沉淀
 * 本来就是拍而不是镜头，镜头已经通过 {@code storyBeatRefs} 引用拍，曲线挂在这里不必动 ShotPlan。
 * 旧冻结产物没有该字段，读回为 null，表示不启用曲线规则。
 *
 * <p>{@code beatType} 是拍型白名单（setup/escalation/turn/climax/resolution/callout）；
 * {@code loopBack} 回指更早一拍的 id（首尾呼应）；{@code shareTrigger} 是本拍触发转发/收藏的钩子文案。
 * 三者都是可选新字段：旧冻结产物读回 null，保持旧判定；只有新 Run 显式带了任一字段，才启用新硬门
 * （见 {@link CreativeContracts#validateBeatEndpoints}），不按 schema 版本一刀切。
 */
public record StoryBeat(String id, String purpose, String audienceEmotion, Double intensity,
                        String beatType, String loopBack, String shareTrigger) {
    public StoryBeat(String id, String purpose, String audienceEmotion) {
        this(id, purpose, audienceEmotion, null);
    }

    public StoryBeat(String id, String purpose, String audienceEmotion, Double intensity) {
        this(id, purpose, audienceEmotion, intensity, null, null, null);
    }

    /** 拍型白名单：导演不能自造拍型。 */
    public static final List<String> BEAT_TYPES =
        List.of("setup", "escalation", "turn", "climax", "resolution", "callout");
}
