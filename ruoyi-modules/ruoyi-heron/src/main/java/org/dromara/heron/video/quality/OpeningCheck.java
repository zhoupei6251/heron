package org.dromara.heron.video.quality;

import org.dromara.heron.domain.creative.HookPlan;
import org.dromara.heron.domain.creative.VoiceLine;
import org.dromara.heron.domain.HeronBusinessException;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 开场机检：讲解稿第一句（前 3 秒）的确定性规则，不调模型。
 *
 * <p>开场规则只在这里维护，唯一调用方是讲解稿契约 {@code VoiceScriptContract#validate}，不另设入口，
 * 避免同一句话被两套黑名单用两个错误码各拒一次。
 *
 * <p>四条闸：非空、可念字数上限、禁寒暄套话、至少一个钩子要素。钩子要素分两类：
 * <ul>
 *   <li>通用要素，任何钩子类型都认：具体数字、反常识断言、冲突/对比、提问且下一句留悬念；</li>
 *   <li>声明要素，只在叙事方案选了对应打法时认：{@code identity_callout} 认「你」+ 具体处境的点名。
 *       点名最容易写成谁都能对号入座的空话，所以必须是叙事阶段有意选的打法，而不是讲解稿随手一个「你」；
 *       点名是否落在 hookText 的主体上，由讲解稿契约的钩子一致性检查兜住。</li>
 * </ul>
 * 每条不通过产出一条 {@link ReviewOpinion}，随讲解稿重试回灌。
 */
public final class OpeningCheck {

    public static final String GATE_EMPTY = "hook_opening_empty";
    public static final String GATE_TOO_LONG = "hook_opening_too_long";
    public static final String GATE_FILLER = "hook_opening_filler";
    public static final String GATE_NO_HOOK = "hook_opening_no_hook";

    /** 开场窗口。 */
    public static final int WINDOW_MS = 3000;
    /** 配音前没有实测语速，沿用 VoiceScriptContract 的预检口径：+12% 语速约 4.8 字/秒。 */
    static final double CHARS_PER_SECOND = 4.8;
    /** 第一句可念字数上限（只数汉字、字母、数字，不数标点）：3 秒 × 4.8 字/秒 = 14 字。 */
    public static final int MAX_CHARS = (int) Math.floor(WINDOW_MS * CHARS_PER_SECOND / 1000);
    /** 认点名为钩子的唯一打法。 */
    public static final String CALLOUT_TYPE = "identity_callout";

    private static final Pattern LEADING_NOISE = Pattern.compile("^[\\s\\p{Punct}，。！？、“”‘’…—「」]+");
    private static final Pattern TRAILING_NOISE = Pattern.compile("[\\s\\p{Punct}，。！？、“”‘’…—「」]+$");
    /** 长的在前：命中时引用最完整的那段原文。 */
    private static final List<String> FILLER_PREFIXES = List.of("今天我们来聊聊", "今天我们来", "今天我们聊", "今天来聊聊",
        "今天给大家", "相信很多人都", "欢迎来到", "大家好", "哈喽", "各位", "嗨");
    /** 「你知道吗」这类只在单独成句时算套话；后面直接接内容（你知道吗为什么…）不在此判。 */
    private static final Pattern FILLER_CLAUSE = Pattern.compile(
        "(?:^|[\\s，。！？、,.!?])(你知道吗|你知道么|你有没有想过|你听说过吗)(?=[\\s，。！？、,.!?…]|$)");
    private static final Pattern STRIP_CLAUSE = Pattern.compile("(你知道吗|你知道么|你有没有想过|你听说过吗)[？?！!，,。.]*");
    private static final Pattern FILLER_ERA = Pattern.compile("在这个[^，。！？,.!?]{0,15}时代");

    /** 阿拉伯数字、百分之、或「数词 + 量词」；单个「一」（一个、一下）不算，「千万别」不算。 */
    private static final Pattern NUMBER = Pattern.compile("\\d|百分之|(?:[零二两三四五六七八九十百千万亿]|一[零一二两三四五六七八九十百千万亿])"
        + "[零一二两三四五六七八九十百千万亿]*[倍成层次年天个块张只米斤吨元岁位人]");
    private static final Pattern COUNTER = Pattern.compile(
        "其实|竟然|居然|反而|并不|并非|根本不|恰恰|错了|误区|误解|没想到|偏偏|从来不|别再|不是.{1,12}而是");
    private static final Pattern CONTRAST = Pattern.compile(
        "却|但|可是|然而|而是|反倒|相反|对比|[vV][sS]|越.{1,6}越|一边.{1,8}一边|比(?!如|较|方|赛|例|分)");
    private static final Pattern QUESTION = Pattern.compile("为什么|为何|怎么|多少|哪[个里种儿]|几[个次年]|[吗呢么]$");
    /** 提问后的下一句：先压住答案（先别…）、点出方向（关键、答案、真相）都算留悬念。 */
    private static final Pattern SUSPENSE = Pattern.compile("答案|真相|没那么简单|先别|关键|秘密|才是|远比");
    private static final Pattern CALLOUT = Pattern.compile("你");
    /** 泛泛的点名：谁都能对号入座，等于没点（narrative.md 同样禁写「你是不是也……」）。 */
    private static final Pattern VAGUE_CALLOUT = Pattern.compile("你们?是不是也|你们?有没有过|很多人都|我们都");

    private OpeningCheck() {
    }

    /**
     * 讲解稿开场机检，不通过直接抛出。
     *
     * @param lines 讲解稿句子；空稿、句数等形状问题归 VoiceScriptContract 判，这里只看前两句
     * @param hook  叙事方案的钩子设计，可空；决定是否认点名，有 hookText 时改写方向会指回它
     * @throws HeronBusinessException 错误码取第一条意见的闸名，消息逐行列出全部意见
     */
    public static void require(List<VoiceLine> lines, HookPlan hook) {
        if (lines == null || lines.isEmpty()) {
            return;
        }
        VoiceLine first = lines.getFirst();
        List<ReviewOpinion> opinions = check("VoiceScript." + first.id(), first.text(),
            lines.size() > 1 ? lines.get(1).text() : null, hook);
        if (!opinions.isEmpty()) {
            throw new HeronBusinessException(409, opinions.getFirst().gate(), ReviewOpinion.render("开场机检未过", opinions));
        }
    }

    /**
     * 检查第一句。
     *
     * @param target 意见定位
     * @param first  第一句原文
     * @param next   第二句原文，可空；只用于判断「提问 + 下一句留悬念」
     * @param hook   叙事方案的钩子设计，可空
     * @return 不通过的意见，按 长度 → 套话 → 钩子 排序；通过时为空表
     */
    public static List<ReviewOpinion> check(String target, String first, String next, HookPlan hook) {
        String text = first == null ? "" : first.strip();
        String hookText = hook == null ? null : hook.hookText();
        String hint = hookText == null || hookText.isBlank() ? "" : "（可从 hookText「" + hookText.strip() + "」取主体与数字）";
        if (text.isEmpty()) {
            return List.of(new ReviewOpinion(GATE_EMPTY, target, "", "第一句为空，开场 " + WINDOW_MS + "ms 没有可听内容",
                "第一句直接说钩子" + hint));
        }
        List<ReviewOpinion> opinions = new ArrayList<>();
        int chars = (int) text.codePoints().filter(Character::isLetterOrDigit).count();
        if (chars > MAX_CHARS) {
            opinions.add(new ReviewOpinion(GATE_TOO_LONG, target, text,
                "第一句 " + chars + " 字，按 " + CHARS_PER_SECOND + " 字/秒约需 " + (int) Math.ceil(chars * 1000 / CHARS_PER_SECOND)
                    + "ms，超出开场 " + WINDOW_MS + "ms（上限 " + MAX_CHARS + " 字）",
                "压到 " + MAX_CHARS + " 字以内：只留主体和钩子要素，铺垫挪到第二句"));
        }
        String filler = filler(text);
        if (filler != null) {
            opinions.add(new ReviewOpinion(GATE_FILLER, target, filler, "寒暄套话占掉开场，观众听不到对象和问题",
                "删掉「" + filler + "」，第一个词就是对象、数字、动作或「你」" + hint));
        }
        String core = STRIP_CLAUSE.matcher(text).replaceAll("").strip();
        boolean callout = hook != null && CALLOUT_TYPE.equals(hook.type());
        if (!hasElement(core) && !(callout && callsOut(core)) && !(asks(core) && suspends(next))) {
            opinions.add(noHook(target, text, core, next, callout, hint));
        }
        return opinions;
    }

    private static ReviewOpinion noHook(String target, String text, String core, String next, boolean callout, String hint) {
        if (asks(core)) {
            String follow = next == null || next.isBlank() ? "缺失" : "「" + next.strip() + "」";
            return new ReviewOpinion(GATE_NO_HOOK, target, text, "第一句是提问，但下一句" + follow + "没有留悬念，问题被直接放掉",
                "下一句先别给答案：用「先别…」「其实」「答案没那么简单」这类转折留住悬念，或补一个具体数字");
        }
        if (callout) {
            return new ReviewOpinion(GATE_NO_HOOK, target, text,
                "叙事方案选了 identity_callout，但第一句没有点到具体的人：没有「你」，或只是「你是不是也」式泛问",
                "用「你」+ 具体行为或处境点名（如「〈每天做某事〉的你」），或补一个具体数字" + hint);
        }
        return new ReviewOpinion(GATE_NO_HOOK, target, text, "第一句没有钩子要素：无具体数字、反常识断言、冲突对比或提问",
            "补一个钩子要素：报出具体数字、说出反常结论，或用「不是…而是…」做对比" + hint);
    }

    private static String filler(String text) {
        String head = LEADING_NOISE.matcher(text).replaceFirst("");
        for (String prefix : FILLER_PREFIXES) {
            if (head.startsWith(prefix)) {
                return prefix;
            }
        }
        Matcher clause = FILLER_CLAUSE.matcher(text);
        if (clause.find()) {
            return clause.group(1);
        }
        Matcher era = FILLER_ERA.matcher(text);
        return era.find() ? era.group() : null;
    }

    private static boolean hasElement(String text) {
        return NUMBER.matcher(text).find() || COUNTER.matcher(text).find() || CONTRAST.matcher(text).find();
    }

    private static boolean callsOut(String text) {
        return CALLOUT.matcher(text).find() && !VAGUE_CALLOUT.matcher(text).find();
    }

    private static boolean asks(String text) {
        if (text.isEmpty()) {
            return false;
        }
        return text.contains("？") || text.contains("?")
            || QUESTION.matcher(TRAILING_NOISE.matcher(text).replaceFirst("")).find();
    }

    private static boolean suspends(String next) {
        if (next == null || next.isBlank()) {
            return false;
        }
        String text = next.strip();
        return hasElement(text) || asks(text) || SUSPENSE.matcher(text).find();
    }
}
