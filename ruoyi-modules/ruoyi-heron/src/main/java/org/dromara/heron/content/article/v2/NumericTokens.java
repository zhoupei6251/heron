package org.dromara.heron.content.article.v2;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 数字/日期 token 的唯一边界规则。
 *
 * <p>旧正则会从 {@code 12345}、{@code 3.14}、{@code v2.0} 中截出子串，导致 Claim 用
 * “23”去原文里命中“12345”，看起来有证据实际是错位匹配。这里用前后断言封闭数字边界：
 * 左侧不能是数字或小数点；右侧是否允许单位由 token 自身是否带单位决定。
 */
public final class NumericTokens {

    /** 1~4 位整数 + 可选小数 + 可选单位；前后都拒绝继续拼接数字。 */
    private static final Pattern NUMBER = Pattern.compile(
        "(?<![\\d.])\\d{1,4}(?:\\.\\d+)?(?![.\\d])(?:%|％|万|亿|元|块|天|年|月|日|号|小时|分钟|秒|个|次|款|台|人|岁|GB|MB|TB)?");

    private NumericTokens() {
    }

    public static Set<String> extract(String text) {
        Set<String> result = new LinkedHashSet<>();
        if (text == null || text.isBlank()) {
            return result;
        }
        Matcher matcher = NUMBER.matcher(text);
        while (matcher.find()) {
            String token = matcher.group();
            if (!token.isBlank()) {
                result.add(token);
            }
        }
        return result;
    }

    public static boolean isNumeric(String token) {
        return token != null && !token.isEmpty() && Character.isDigit(token.charAt(0));
    }

    /** token 以数字或小数点结尾时，右侧必须断开；带“年/月/天”等单位时允许紧接数字。 */
    static boolean endsWithNumber(String token) {
        if (token == null || token.isEmpty()) {
            return false;
        }
        char last = token.charAt(token.length() - 1);
        return Character.isDigit(last) || last == '.';
    }

    static boolean isDigitOrDot(char value) {
        return Character.isDigit(value) || value == '.';
    }
}
