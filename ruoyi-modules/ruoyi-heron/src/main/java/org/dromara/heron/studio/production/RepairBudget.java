package org.dromara.heron.studio.production;

/**
 * 返工源码的输入预算，单位是 token 而不是字符。
 *
 * <p>同样 24_000 字符，中文 HTML 约 24_000 token，纯 ASCII 的代码约 6_000 token——按字符设限
 * 等于让中文内容偷偷多用四倍上下文，反过来又让英文代码被过早判定超限、退回从零重画。
 * 这里把 CJK 与 ASCII 分开计数，换成估算 token 后再比预算。
 *
 * <p>这是估算，不是模型账单：AgentScope 的 {@code Model} 只暴露 modelName，拿不到上下文窗口；
 * 真实 inputTokens 要等一轮跑完才由 {@code PostReasoningEvent.getChatUsage()} 给出。
 * 所以预算取保守档，校准入口留在 {@code ShotDirectorAgent} 的用量钩子里——那里已经拿到真实值，
 * 将来要做「上次实测比例修正本次估算」从这里接，不必再动调用方。
 */
final class RepairBudget {

    /** 手写稿整份 HTML 的输入预算（token）。没有运行时，全部是画面内容。 */
    static final int SOURCE_TOKENS = 9_000;

    /** 声明式稿在运行时之外的余量：模板、场景声明，以及估算本身的误差。 */
    static final int RUNTIME_BASE_TOKENS = 1_200;

    private RepairBudget() { }

    /**
     * 估算 token：CJK 字符与全角标点各算 1 个，其余每 4 字符算 1 个（向上取整）。
     *
     * <p>HTML 的标签、CSS、JS 都是 ASCII，中文只在文案和注释里，所以混合内容也能算得比较准。
     * 代理对（emoji）会按两个窄字符计，偏差远小于阈值本身的保守余量。
     */
    static int tokens(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int wide = 0;
        for (int i = 0; i < text.length(); i++) {
            if (isWide(text.charAt(i))) {
                wide++;
            }
        }
        return wide + (text.length() - wide + 3) / 4;
    }

    /** CJK 表意文字、中文标点、全角符号、假名与谚文：一个字符基本就是一个 token。 */
    private static boolean isWide(char c) {
        return (c >= 0x4E00 && c <= 0x9FFF) || (c >= 0x3400 && c <= 0x4DBF)
            || (c >= 0x3000 && c <= 0x303F) || (c >= 0xFF00 && c <= 0xFFEF)
            || (c >= 0x3040 && c <= 0x30FF) || (c >= 0xAC00 && c <= 0xD7AF);
    }
}
