package org.dromara.heron.domain.vo;

import java.util.List;

/**
 * 两条固定业务线的能力状态，内容脱敏。
 *
 * @param news       新闻视频线能力
 * @param musicVideo 音乐视频线能力
 */
public record ProductionCapabilitiesVo(Capability news, Capability musicVideo) {

    /**
     * 一条产线的本地能力；只报告本地执行条件，不触发外部模型/TTS 调用。
     *
     * @param configured 本地执行条件是否已配置
     * @param available  当前是否可执行
     * @param reasons    不可用或降级的原因
     * @param capacity   并发容量
     */
    public record Capability(boolean configured, boolean available, List<String> reasons, int capacity) {
    }
}
