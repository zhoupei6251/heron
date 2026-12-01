package org.dromara.heron.service.impl.shared.support;

/** 模型常把 JSON 包在 ```json 围栏里；解析前统一剥掉围栏，不猜正文。 */
public final class ModelJson {

    private ModelJson() { }

    /**
     * 去掉模型输出外层的 ```json 围栏并 strip；没有围栏或围栏不完整时原样返回（strip 后）。
     *
     * @return 可直接交给 JSON 解析器的文本；入参为 null 时返回 null
     */
    public static String unwrap(String text) {
        if (text == null) return null;
        String trimmed = text.strip();
        if (!trimmed.startsWith("```")) return trimmed;
        int firstLine = trimmed.indexOf('\n');
        int end = trimmed.lastIndexOf("```");
        if (firstLine < 0 || end <= firstLine) return trimmed;
        return trimmed.substring(firstLine + 1, end).strip();
    }

    /**
     * 截到第一个完整的 JSON 对象或数组。
     *
     * <p>模型有时在 JSON 之后再补一句说明或第二个对象，严格解析会因 trailing token 直接失败。
     * 这里按括号配对（跳过字符串内的括号）取第一个值，后面的内容一律丢弃。
     *
     * @return 第一个完整 JSON 值的文本；找不到起始括号时原样返回
     */
    public static String firstValue(String text) {
        String trimmed = text == null ? "" : text.strip();
        int start = -1;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c == '{' || c == '[') {
                start = i;
                break;
            }
        }
        if (start < 0) {
            return trimmed;
        }
        char open = trimmed.charAt(start);
        char close = open == '{' ? '}' : ']';
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = start; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == open) {
                depth++;
            } else if (c == close) {
                depth--;
                if (depth == 0) {
                    return trimmed.substring(start, i + 1);
                }
            }
        }
        return trimmed.substring(start);
    }
}
