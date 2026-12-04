package org.dromara.heron.studio.media;

import org.dromara.heron.domain.HeronBusinessException;

/**
 * 封面文案卡：从钩子方案提取主文案与反差信息，并记录三版候选里选中了哪一版。
 *
 * <p>它不是渲染参数，而是可复核的选择依据：同一段钩子文案，三版布局各做一次，
 * 人工或后续模型挑一版；选择理由随封面一起冻结，避免「觉得这版好看」成为不可追溯的结论。
 */
public record CoverBrief(String headline, String contrast, int variants, int selected, String reason) {

    /** 竖屏封面主文案上限；超过 12 字在手机上会缩成看不清的一行。 */
    public static final int MAX_HEADLINE = 12;
    private static final int MAX_CONTRAST = 16;

    public CoverBrief {
        headline = trim(headline, MAX_HEADLINE);
        contrast = trim(contrast, MAX_CONTRAST);
        reason = reason == null ? "" : reason.strip();
        if (variants < 1 || variants > 3) {
            throw new HeronBusinessException(400, "cover_brief_invalid", "封面候选只支持 1–3 版");
        }
        if (selected < 0 || selected >= variants) {
            throw new HeronBusinessException(400, "cover_brief_invalid", "选中的封面版本越界");
        }
    }

    /** 从钩子方案生成；没有前 3 秒字幕时退回整段 hook，仍然要求非空才有文字层。 */
    public static CoverBrief from(String hookText, String firstFramePromise, int selected, String reason) {
        String headline = hookText == null || hookText.isBlank() ? null : hookText.strip();
        String contrast = contrastOf(firstFramePromise);
        return new CoverBrief(headline, contrast, 3, selected, reason);
    }

    /** 没有钩子方案时的空文案卡：三版只做底图，默认选中间版（运动量最大帧）。 */
    public static CoverBrief empty() {
        return new CoverBrief("", "", 3, 1, "没有可用的钩子文案，保留抽帧底图");
    }

    /** 反差信息优先取第一帧承诺里的数字或比例；没有数字就取前 16 字。 */
    private static String contrastOf(String firstFramePromise) {
        if (firstFramePromise == null || firstFramePromise.isBlank()) {
            return "";
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern
            .compile("\\d+(?:\\.\\d+)?\\s*(?:%|倍|块|层|个|秒|帧)?").matcher(firstFramePromise);
        if (matcher.find()) {
            return matcher.group().strip();
        }
        return firstFramePromise.strip();
    }

    private static String trim(String value, int max) {
        if (value == null) {
            return "";
        }
        String stripped = value.strip();
        if (stripped.codePointCount(0, stripped.length()) <= max) {
            return stripped;
        }
        int end = stripped.offsetByCodePoints(0, max);
        return stripped.substring(0, end);
    }
}
