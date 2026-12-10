package org.dromara.heron.content.article.v2;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** 成稿闸和 Claim 编译共用的数字/日期边界；不从金额、小数或版本号里截子串。 */
public final class NumericTokens {

    private static final String MONTH_DAY = "\\d{1,2}\\h*月\\h*\\d{1,2}\\h*[日号]";
    private static final String YEAR = "\\d{4}\\h*年\\h*";
    private static final Pattern FULL_DATE = Pattern.compile(YEAR + "(" + MONTH_DAY + ")");
    private static final String DECIMAL = "(?:\\d{1,3}(?:[,，]\\d{3})+|\\d+)(?:\\.\\d+)?";
    private static final Pattern NUMBER = Pattern.compile("(?<![\\d.+−-])(?:"
        + "(?:" + YEAR + ")?" + MONTH_DAY + "|\\d{4}[-/]\\d{1,2}[-/]\\d{1,2}|\\d+(?:\\.\\d+){2,}"
        + "|[+−-]?" + DECIMAL + "(?:[-–—~～至]" + DECIMAL + ")?(?!\\d|\\.\\d|[,，]\\d{3})"
        + "(?:\\h*(?:[万亿](?:元|人|个|台|次)?|%|％|元|块|天|年|月|日|号|小时|分钟|秒|个|次|款|台|人|岁|GB|MB|TB))?"
        + ")(?!\\d|\\.\\d)");

    private NumericTokens() {
    }

    /** 返回原样 token，便于报告出错原句；对照时再做有限的格式归一。 */
    public static Set<String> extract(String text) {
        Set<String> result = new LinkedHashSet<>();
        if (text != null) {
            NUMBER.matcher(text).results().forEach(match -> result.add(match.group()));
        }
        return result;
    }

    /** 返回当前证据里找不到的完整数字或日期。 */
    public static List<String> unsupported(String text, String evidence) {
        Set<String> allowed = evidenceTokens(evidence);
        return extract(text).stream().filter(token -> !allowed.contains(canonical(token))).toList();
    }

    public static boolean supports(String evidence, String token) {
        return token != null && NUMBER.matcher(token.strip()).matches()
            && evidenceTokens(evidence).contains(canonical(token));
    }

    public static boolean isNumeric(String token) {
        if (token == null || token.isEmpty()) return false;
        int first = "+−-".indexOf(token.charAt(0)) >= 0 ? 1 : 0;
        return first < token.length() && Character.isDigit(token.charAt(first));
    }

    private static Set<String> evidenceTokens(String text) {
        Set<String> result = new LinkedHashSet<>();
        for (String token : extract(text)) {
            result.add(canonical(token));
            var date = FULL_DATE.matcher(token);
            // 可以引用完整日期的月日，不允许反向从一条月日补出年份。
            if (date.matches()) result.add(canonical(date.group(1)));
        }
        return result;
    }

    private static String canonical(String token) {
        return token.replaceAll("[\\h,，]", "").replace('％', '%').replace('−', '-');
    }
}
