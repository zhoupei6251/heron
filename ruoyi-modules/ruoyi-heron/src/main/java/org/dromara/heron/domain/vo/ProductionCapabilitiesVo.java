package org.dromara.heron.domain.vo;

import java.util.List;

/**
 * Vibe 视频与音乐视频的执行能力状态（本地条件，脱敏）。
 *
 * @param news       Vibe 知识视频（含创意引擎队列与取证适配）
 * @param musicVideo 音乐视频（独立产品线占位）
 */
public record ProductionCapabilitiesVo(Capability news, Capability musicVideo) {

    /**
     * 一条执行能力；只报告本地条件，不触发外部模型/TTS。
     *
     * @param configured 本地执行条件是否已配置
     * @param available  当前是否可执行
     * @param reasons    不可用或降级的原因
     * @param capacity   并发容量
     */
    public record Capability(boolean configured, boolean available, List<String> reasons, int capacity) {
    }
}
