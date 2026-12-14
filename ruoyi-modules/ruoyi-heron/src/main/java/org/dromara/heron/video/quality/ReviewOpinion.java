package org.dromara.heron.video.quality;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 审片可执行意见：机检与模型审片的不通过结果统一成这一形状，回灌修复环时每条都能照着改。
 *
 * @param gate   闸名，稳定错误码（{@link RepairClassification#fromErrorCode} 可归类）
 * @param target 定位：{@code VoiceScript.<句 id>} 或 shotId
 * @param quote  违规输入片段，原文引用
 * @param why    为什么拒
 * @param fix    一条改写方向
 */
public record ReviewOpinion(String gate, String target, String quote, String why, String fix) {

    /** 单行，按「｜」分段，与创意审片 finding（shotId｜看到｜改成｜保留）同形，修复模型按同一种格式读。 */
    public String line() {
        return target + "｜闸：" + gate + "｜原文：「" + quote + "」｜为什么：" + why + "｜改成：" + fix;
    }

    /** 多条意见拼成一段错误信息：标题一行，之后每条一行。 */
    public static String render(String title, List<ReviewOpinion> opinions) {
        return title + "：\n" + opinions.stream().map(ReviewOpinion::line).collect(Collectors.joining("\n"));
    }
}
