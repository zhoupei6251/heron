package org.dromara.heron.domain.creative;

import java.util.List;

/**
 * 前 3 秒的注意力设计。{@code hook} 是给整段叙事的一句话概述，这里必须落到可执行的四件事：
 * 钩子类型、第一帧承诺、好奇缺口、前 3 秒字幕原文，以及五维评分。
 *
 * <p>评分不是审美评价，而是可复核的结构检查：越具体、越直接指向观众、代价越明确、
 * 缺口越清楚、句子越短，观众越可能在划走前停下来。总分低于 {@link CreativeContracts#HOOK_MIN_TOTAL} 在写稿阶段退回。
 */
public record HookPlan(String type, String firstFramePromise, String curiosityGap, String hookText,
                       HookScore score) {

    /** 钩子类型白名单：类型决定首镜构图和字幕句式，导演不能自造。 */
    public static final List<String> TYPES = List.of("counterintuitive", "number_shock", "identity_callout",
        "conflict", "visual_spectacle");

    /** 兼容旧调用点；旧产物没有评分时按 0 分处理，由校验层决定是否放行。 */
    public HookPlan(String type, String firstFramePromise, String curiosityGap, String hookText) {
        this(type, firstFramePromise, curiosityGap, hookText, null);
    }

    public int total() {
        return score == null ? 0 : score.total();
    }
}
