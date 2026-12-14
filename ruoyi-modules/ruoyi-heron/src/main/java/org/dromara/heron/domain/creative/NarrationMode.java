package org.dromara.heron.domain.creative;

import org.dromara.heron.domain.HeronBusinessException;

/**
 * 音轨表达方式：讲解旁白（voiceover）或纯配乐（music）。
 *
 * <p>它和看板、动画一样是表达方式，不是产品线，也不是证据来源；不新增 biz_type 或 Pipeline。
 * 默认 {@link #AUTO}：由叙事模型按题材判断——它给出 {@code narrationReason} 即选讲解，不给即选纯配乐。
 * 人工在制作单 {@code expressionHints.narrationMode} 写明 voiceover / music 时以人为准；
 * 配置 {@code heron.production.creative-narration-mode} 只在需要全线锁定时才改成具体值。
 */
public final class NarrationMode {

    /** 讲解稿先行：逐句配音实测，分镜按句窗排，人声为主、配乐垫底。 */
    public static final String VOICEOVER = "voiceover";
    /** 纯配乐 + 字幕：保持现有无旁白路径。 */
    public static final String MUSIC = "music";
    /** 由叙事模型按题材决定。 */
    public static final String AUTO = "auto";

    private NarrationMode() {
    }

    /**
     * 解析本次 Run 请求的音轨方式（模型决定之前）。
     *
     * @param hint       制作单里的人工指定，可空
     * @param configured 配置值，可空；空时为 {@link #AUTO}
     * @return {@link #VOICEOVER}、{@link #MUSIC} 或 {@link #AUTO}
     * @throws HeronBusinessException 显式给了非法值时直接拒，不静默改成默认
     */
    public static String resolve(String hint, String configured) {
        if (hint != null && !hint.isBlank()) {
            String mode = require(hint.strip(), "制作单 expressionHints.narrationMode");
            if (!AUTO.equals(mode)) {
                return mode;
            }
        }
        if (configured != null && !configured.isBlank()) {
            return require(configured.strip(), "配置 heron.production.creative-narration-mode");
        }
        return AUTO;
    }

    /**
     * 叙事方案出来后定下最终方式：请求已锁定就照办；{@link #AUTO} 时听模型的——
     * 模型写了为何必须讲出来（{@code narrationReason}）即讲解，否则纯配乐。
     */
    public static String decide(String requested, CreativeBrief brief) {
        if (!AUTO.equals(requested)) {
            return requested;
        }
        return brief != null && brief.voiceRequired() ? VOICEOVER : MUSIC;
    }

    public static boolean valid(String mode) {
        return VOICEOVER.equals(mode) || MUSIC.equals(mode) || AUTO.equals(mode);
    }

    private static String require(String mode, String where) {
        if (!valid(mode)) {
            throw new HeronBusinessException(409, "narration_mode_invalid",
                where + " 只能是 auto、voiceover 或 music，当前 " + mode);
        }
        return mode;
    }
}
