package org.dromara.heron.domain.creative;

/** 音频例外必须带依据；旧版默认无旁白。 */
public record VideoSpec(int width, int height, int fps, String audioMode, String narrationReason) {
    public static final VideoSpec VERTICAL_NO_VOICE = new VideoSpec(1080, 1920, 30, "NO_VOICE", null);
}
