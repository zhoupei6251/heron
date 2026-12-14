package org.dromara.heron.domain.creative;

import org.dromara.heron.domain.HeronBusinessException;

/**
 * 音轨表达方式：讲解旁白（voiceover）或纯配乐（music）。
 *
 * <p>它和看板、动画一样是表达方式，不是产品线，也不是证据来源；不新增 biz_type 或 Pipeline。
 * 制作单 {@code expressionHints.narrationMode} 显式值优先，其次取配置默认值。
 */
public final class NarrationMode {

    /** 讲解稿先行：逐句配音实测，分镜按句窗排，人声为主、配乐垫底。 */
    public static final String VOICEOVER = "voiceover";
    /** 纯配乐 + 字幕：保持现有无旁白路径。 */
    public static final String MUSIC = "music";

    private NarrationMode() {
    }

    /**
     * 解析本次 Run 的音轨模式。
     *
     * @param hint       制作单里的偏好，可空
     * @param configured 配置默认值，可空；空时退回 {@link #MUSIC}（旧行为）
     * @return {@link #VOICEOVER} 或 {@link #MUSIC}
     * @throws HeronBusinessException 显式给了非法值时直接拒，不静默改成默认
     */
    public static String resolve(String hint, String configured) {
        if (hint != null && !hint.isBlank()) {
            return require(hint.strip(), "制作单 expressionHints.narrationMode");
        }
        if (configured != null && !configured.isBlank()) {
            return require(configured.strip(), "配置 heron.production.creative-narration-mode");
        }
        return MUSIC;
    }

    public static boolean valid(String mode) {
        return VOICEOVER.equals(mode) || MUSIC.equals(mode);
    }

    private static String require(String mode, String where) {
        if (!valid(mode)) {
            throw new HeronBusinessException(409, "narration_mode_invalid",
                where + " 只能是 voiceover 或 music，当前 " + mode);
        }
        return mode;
    }
}
