package org.dromara.heron.studio.production;

import org.dromara.heron.domain.CreativeContracts.HookPlan;
import org.dromara.heron.domain.CreativeContracts.ShotPlan;
import org.dromara.heron.studio.media.CoverBrief;
import org.dromara.heron.studio.quality.RepairClassification;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Vibe 跨对象注意力契约：核验 {@link HookPlan} 的第一帧承诺与钩子字幕，能否被首镜的
 * caption / composition / actions 兑现，并与封面文案保持同一主体。
 *
 * <p>这是确定性的结构核验，不调用模型、不渲染画面：判据只取可机器判定的最小替代
 * （承诺主体关键词在字幕/构图/动作中命中、数字一致、封面主体一致）。模型五维自评分
 * （{@code HookScore}）只作为启发式信号记录在 {@link Result#hookScoreTotal()}，
 * 既不能单独判 PASS，也不能抵消任一硬检查的 REJECT。
 *
 * <p>检查项与错误码：
 * <ul>
 *   <li>{@code attention_promise_subject_missing}：承诺主体未出现在首镜字幕（NARRATIVE）；</li>
 *   <li>{@code attention_hook_text_contradiction}：hookText 与首镜字幕在数字/对象上矛盾（NARRATIVE）；</li>
 *   <li>{@code attention_promise_unfulfilled}：构图与动作都没兑现承诺主体（VISUAL）；</li>
 *   <li>{@code attention_cover_mismatch}：封面主文案与钩子/首镜主体不一致（VISUAL）。</li>
 * </ul>
 */
public final class AttentionContract {

    public static final String CODE_PROMISE_SUBJECT_MISSING = "attention_promise_subject_missing";
    public static final String CODE_HOOK_TEXT_CONTRADICTION = "attention_hook_text_contradiction";
    public static final String CODE_PROMISE_UNFULFILLED = "attention_promise_unfulfilled";
    public static final String CODE_COVER_MISMATCH = "attention_cover_mismatch";

    private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");
    private static final Pattern CJK_RUN = Pattern.compile("[\\u4e00-\\u9fff]+");
    private static final Pattern LATIN_WORD = Pattern.compile("[a-zA-Z][a-zA-Z0-9]{2,}");

    /** 语法/功能词：不算承诺主体，避免把「画面、中央、变成」误当成要命中的对象。 */
    private static final Set<String> STOPWORDS = Set.of(
        "画面", "中央", "出现", "变成", "一块", "一个", "一张", "两只", "上面", "下面", "里面",
        "第一", "镜头", "我们", "可以", "看到", "展示", "同时", "然后", "直接", "已经", "这个",
        "那个", "什么", "为什么", "时候", "一下", "起来", "进去", "出来", "主体", "帧",
        "上", "下", "里", "中", "前", "后", "再", "又", "就", "都", "把", "被", "让", "给",
        "向", "从", "到", "它", "他", "她", "你", "我", "不", "没", "有", "是", "在", "和",
        "与", "或", "而", "但", "则", "之", "其", "此", "该", "每", "各", "等", "很", "最",
        "更", "越", "的", "了", "着", "过", "吗", "呢", "吧", "啊", "呀", "哦");

    private AttentionContract() {
    }

    /** 单条检查结果。 */
    public record Check(String code, boolean passed, String detail) { }

    /**
     * 契约裁决。
     *
     * @param passed           true 表示所有硬检查通过；false 时 {@code code}/{@code category}/{@code reasons} 有值
     * @param code             首个未通过检查的错误码；全通过为 null
     * @param category         失败分类，由错误码映射；全通过为 null
     * @param reasons          人可读的未通过原因，逐条对应硬检查
     * @param checks           各检查项的明细（含通过项），供复盘与指标归因
     * @param hookScoreTotal   模型五维自评分总分，仅启发式信号
     * @param scoreHeuristicOnly 恒为 true：自评分不参与 PASS/REJECT 决策
     */
    public record Result(boolean passed, String code, RepairClassification category,
                         List<String> reasons, List<Check> checks, int hookScoreTotal,
                         boolean scoreHeuristicOnly) {

        public boolean rejected() {
            return !passed;
        }
    }

    /**
     * 执行跨对象核验。
     *
     * @param hook         钩子方案；null 表示旧冻结产物，不启用本硬门，直接 PASS
     * @param openingShots 首镜段分镜（开场截止点前的镜头）
     * @param cover        封面文案卡；null 或空主文案表示封面文案尚未产生，封面检查跳过
     * @return 结构化裁决
     */
    public static Result check(HookPlan hook, List<ShotPlan> openingShots, CoverBrief cover) {
        List<Check> checks = new ArrayList<>();
        List<String> reasons = new ArrayList<>();
        if (hook == null) {
            checks.add(new Check("hook_plan_absent", true, "旧冻结产物无 HookPlan，跳过注意力契约"));
            return new Result(true, null, null, List.of(), List.copyOf(checks), 0, true);
        }
        List<ShotPlan> shots = openingShots == null ? List.of() : openingShots;
        String captions = joinCaptions(shots);
        String composition = joinComposition(shots);
        String actions = joinActions(shots);

        // 检查 1：第一帧承诺的主体必须在首镜字幕中出现。
        Set<String> promiseSubjects = keywords(hook.firstFramePromise());
        boolean subjectInCaption = promiseSubjects.isEmpty() || containsAny(promiseSubjects, captions);
        checks.add(new Check(CODE_PROMISE_SUBJECT_MISSING, subjectInCaption,
            subjectInCaption ? "承诺主体已落在首镜字幕" : "承诺主体未出现在首镜字幕：" + hook.firstFramePromise()));
        if (!subjectInCaption) {
            reasons.add("第一帧承诺的主体未出现在首镜字幕中：" + hook.firstFramePromise());
        }

        // 检查 2：hookText 与首镜字幕不能在数字或对象上矛盾。
        Set<String> hookSubjects = keywords(hook.hookText());
        boolean numbersConsistent = numbersConsistent(hook.hookText(), captions);
        boolean hookSubjectInCaption = hookSubjects.isEmpty() || containsAny(hookSubjects, captions);
        boolean hookConsistent = numbersConsistent && hookSubjectInCaption;
        checks.add(new Check(CODE_HOOK_TEXT_CONTRADICTION, hookConsistent,
            hookConsistent ? "钩子字幕与首镜字幕一致" : "钩子字幕与首镜字幕在数字或对象上矛盾：" + hook.hookText()));
        if (!hookConsistent) {
            reasons.add("前 3 秒字幕与首镜字幕矛盾（数字或对象对不上）：" + hook.hookText());
        }

        // 检查 3：构图或动作至少一项兑现承诺主体。
        boolean fulfilled = promiseSubjects.isEmpty()
            || containsAny(promiseSubjects, composition) || containsAny(promiseSubjects, actions);
        checks.add(new Check(CODE_PROMISE_UNFULFILLED, fulfilled,
            fulfilled ? "构图或动作兑现了承诺主体" : "构图与动作都没有兑现第一帧承诺的主体"));
        if (!fulfilled) {
            reasons.add("构图与动作都没有兑现第一帧承诺的主体");
        }

        // 检查 4：封面主文案必须与钩子/首镜主体一致；只生成三张图不算通过。
        boolean coverConsistent = true;
        if (cover != null && !cover.headline().isBlank()) {
            Set<String> headlineSubjects = keywords(cover.headline());
            Set<String> anchor = !hookSubjects.isEmpty() ? hookSubjects : keywords(captions);
            coverConsistent = headlineSubjects.isEmpty() || intersects(headlineSubjects, anchor);
        }
        checks.add(new Check(CODE_COVER_MISMATCH, coverConsistent,
            coverConsistent ? "封面文案与钩子/首镜主体一致" : "封面主文案与钩子/首镜主体不一致：" + cover.headline()));
        if (!coverConsistent) {
            reasons.add("封面主文案与钩子/首镜主体不一致：" + cover.headline());
        }

        boolean passed = subjectInCaption && hookConsistent && fulfilled && coverConsistent;
        String code = passed ? null : checks.stream().filter(check -> !check.passed())
            .map(Check::code).findFirst().orElse(null);
        RepairClassification category = passed ? null : RepairClassification.fromErrorCode(code);
        int scoreTotal = hook.score() == null ? 0 : hook.score().total();
        return new Result(passed, code, category, List.copyOf(reasons), List.copyOf(checks), scoreTotal, true);
    }

    private static String joinCaptions(List<ShotPlan> shots) {
        return String.join(" ", shots.stream().map(ShotPlan::caption).toList());
    }

    private static String joinComposition(List<ShotPlan> shots) {
        return String.join(" ", shots.stream().map(ShotPlan::composition).toList());
    }

    private static String joinActions(List<ShotPlan> shots) {
        List<String> descriptions = new ArrayList<>();
        shots.forEach(shot -> shot.actions().forEach(action -> descriptions.add(action.description())));
        return String.join(" ", descriptions);
    }

    private static boolean containsAny(Set<String> subjects, String text) {
        return subjects.stream().anyMatch(text::contains);
    }

    private static boolean intersects(Set<String> left, Set<String> right) {
        return left.stream().anyMatch(right::contains);
    }

    /** hookText 里出现的每个数字都必须能在首镜字幕里找到同一数值。 */
    private static boolean numbersConsistent(String hookText, String captions) {
        Matcher matcher = NUMBER.matcher(hookText == null ? "" : hookText);
        while (matcher.find()) {
            if (!captions.contains(matcher.group())) {
                return false;
            }
        }
        return true;
    }

    /**
     * 提取候选主体词：CJK 连续段切成二字片段，拉丁词整词保留；纯语法/功能片段丢弃。
     * 匹配口径为子串包含，宁宽勿窄——正例不应被分词差异误杀。
     */
    private static Set<String> keywords(String text) {
        Set<String> subjects = new LinkedHashSet<>();
        if (text == null || text.isBlank()) {
            return subjects;
        }
        Matcher cjk = CJK_RUN.matcher(text);
        while (cjk.find()) {
            String run = cjk.group();
            for (int i = 0; i + 2 <= run.length(); i++) {
                String fragment = run.substring(i, i + 2);
                if (!STOPWORDS.contains(fragment) && !isStopwordFragment(fragment)) {
                    subjects.add(fragment);
                }
            }
        }
        Matcher latin = LATIN_WORD.matcher(text);
        while (latin.find()) {
            subjects.add(latin.group().toLowerCase(Locale.ROOT));
        }
        return subjects;
    }

    /** 二字片段里两个字都在功能字集合里时，不算主体。 */
    private static boolean isStopwordFragment(String fragment) {
        for (int i = 0; i < fragment.length(); i++) {
            if (!STOPWORDS.contains(String.valueOf(fragment.charAt(i)))) {
                return false;
            }
        }
        return true;
    }
}
