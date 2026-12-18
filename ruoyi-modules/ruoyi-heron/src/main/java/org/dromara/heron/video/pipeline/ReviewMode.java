package org.dromara.heron.video.pipeline;

import org.dromara.heron.domain.HeronBusinessException;

/**
 * 视频审片模式：AI 视觉模型评审，或只跑确定性技术检查后交人工审片。
 *
 * <p>HUMAN_REVIEW 不调用视觉模型，也不写视觉 PASS；成片以 {@code HUMAN_REVIEW} 裁决冻结，
 * 由审片人通过现有版本审核接口批准或驳回。模式随新 Run 的冻结输入落盘，旧快照缺省为 AI_VISION。
 */
public enum ReviewMode {
    AI_VISION,
    HUMAN_REVIEW;

    /**
     * 解析冻结输入里的审查模式；缺省按旧口径 AI_VISION，未知值 fail closed。
     *
     * @param value 配置或冻结输入中的模式名
     * @return 解析后的模式
     * @throws HeronBusinessException 409 {@code review_mode_invalid} 模式名未知
     */
    public static ReviewMode parse(String value) {
        if (value == null || value.isBlank()) {
            return AI_VISION;
        }
        try {
            return ReviewMode.valueOf(value.trim());
        } catch (IllegalArgumentException e) {
            throw new HeronBusinessException(409, "review_mode_invalid", "未知视频审片模式：" + value);
        }
    }
}
