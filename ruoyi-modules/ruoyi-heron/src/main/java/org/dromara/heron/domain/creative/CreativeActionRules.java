package org.dromara.heron.domain.creative;

import java.util.List;

import static org.dromara.heron.domain.creative.CreativeContracts.ACTION_EVIDENCE_MS;
import static org.dromara.heron.domain.creative.CreativeContracts.OPENING_MS;
import static org.dromara.heron.domain.creative.CreativeContracts.require;

/** 校验开场动作、悬置节奏和构图承诺。 */
final class CreativeActionRules {

    /** 分镜 actions 中标了悬置/等待：审片豁免与契约对齐用。 */
    private static final java.util.regex.Pattern WAIT_BEAT =
        java.util.regex.Pattern.compile(".*(等待|停住|悬置|屏息|等待选择|题目悬置|轻微呼吸).*");
    /** 入场/就位只建立画面，不算开场知识动作的“结果证据”。 */
    private static final java.util.regex.Pattern SETUP_ACTION =
        java.util.regex.Pattern.compile(".*(入场|就位|入画|主体出现|画面建立).*");
    /** 与等待段不宜叠在同镜的主变化动词；「翻倍发生的条件」是解释句，不是可见变化。 */
    private static final java.util.regex.Pattern MAJOR_CHANGE =
        java.util.regex.Pattern.compile(".*(生长|堆叠|长成|翻倍(?!的?(?:条件|原因|发生))|对折|折起|冲出|层数|加厚).*");
    /** 蒙太奇式复述（重放/扫过/回放）：复述已有变化，不是新的知识变化，不参与悬置后主变化判定。 */
    private static final java.util.regex.Pattern REPLAY_MONTAGE =
        java.util.regex.Pattern.compile(".*(重放|回放|扫过|快进|闪回|重现|重演).*");
    /** 并排比分镜要求两个可比较的主体；composition 只有单一主体却声明并排比时整片退回。 */
    private static final java.util.regex.Pattern SIDE_BY_SIDE =
        java.util.regex.Pattern.compile(".*(并排|左右|对照|两侧|比较).*");
    /** composition 里表示「会动」的动词；含这些词的分句必须在 actions 有动作兑现。 */
    private static final List<String> MOTION_VERBS = List.of("前进", "滚动", "跳动", "翻转", "生长", "攀升", "升起",
        "滑出", "弹出", "加速", "切换", "翻倍", "缩小", "放大", "旋转", "位移", "冲出", "冒出", "亮起", "点亮",
        "飞入", "落下", "增长", "加厚", "减半", "拉长", "缩短", "对折", "折起", "叠高", "推移", "延伸", "收缩");

    private CreativeActionRules() { }

    /**
     * 并排比构图判据：文字里能读出左右/并排/对照/两侧之类的对照关系。
     *
     * @param composition 构图文字，可为 null
     * @return true 表示能读出两个可比较主体
     */
    static boolean describesSideBySide(String composition) {
        return composition != null && SIDE_BY_SIDE.matcher(composition).find();
    }

    /**
     * 新分镜须在开场取样窗口内留出动作证据；旧冻结分镜仍可按实际可见部分回放。
     *
     * <p>开场边界镜（起点已在截止点前不足一个证据窗口）不参与本项：它在 12s 内只剩不到
     * {@link CreativeContracts#ACTION_EVIDENCE_MS}，任何动作都必然落在开场后；把它当开场镜只会要求
     * 「动作在镜头开始前发生」。这类镜头交给开场后的正常审片，不再按开场动作判死。
     *
     * <p>跨过截止点的长镜头只要求窗口内至少有一个可见动作结果，不要求整镜所有动作都挤进
     * 12s：真跑 math 里 s4 从 9.3s 开始、第三段动作在 12.8s，前两段已经给了开场证据，
     * 按「所有动作」判会把正常的长镜头每轮打回。
     */
    static void validateOpeningActions(Storyboard storyboard) {
        for (ShotPlan shot : storyboard.shots()) {
            if (shot.startMs() >= OPENING_MS - ACTION_EVIDENCE_MS) {
                break;
            }
            int latest = Math.min(shot.endMs(), OPENING_MS) - ACTION_EVIDENCE_MS;
            boolean evidenced = false;
            for (VisualAction action : shot.actions()) {
                if (action == shot.actions().getLast() && isHoldAction(action)) {
                    continue;
                }
                // 入场/就位只是把主体放上画面，不是“动作结果”；不能拿它给晚到的知识变化作证。
                if (SETUP_ACTION.matcher(action.description()).find()) {
                    continue;
                }
                if (action.timeMs() <= latest) {
                    evidenced = true;
                    continue;
                }
                require(evidenced, "Storyboard." + shot.shotId() + ": 开场动作「"
                    + action.description() + "」开始于 " + action.timeMs() + "ms，最迟须在 " + latest
                    + "ms 开始以留出 " + ACTION_EVIDENCE_MS + "ms 展示结果；需要晚揭示则移到开场后的镜头");
                break;
            }
        }
    }

    /** 可短暂停留的末段状态，与必须呈现结果的主体动作区分。 */
    static boolean isHoldAction(VisualAction action) {
        return WAIT_BEAT.matcher(action.description()).matches() && !MAJOR_CHANGE.matcher(action.description()).matches();
    }

    /**
     * 动作表与时间线口径：悬置/等待之后不得再排主变化；mystery 开场镜 actions 条数上限。
     * Golden math/psychology 真跑里「等待选择」与审片「要持续动」矛盾的契约侧收口。
     */
    static void validateShotActions(ShotPlan shot, String storyGrammar, String where) {
        if ("mystery".equals(storyGrammar) && "s1".equals(shot.shotId()) && shot.startMs() == 0) {
            require(shot.actions().size() <= 3,
                where + ": mystery 开场镜 actions 超过 3 项，应合并为入场、一次提问动作、可选悬置");
        }
        for (VisualAction wait : shot.actions()) {
            if (!WAIT_BEAT.matcher(wait.description()).matches()) {
                continue;
            }
            int waitAt = wait.timeMs();
            for (VisualAction other : shot.actions()) {
                if (other == wait) {
                    continue;
                }
                if (REPLAY_MONTAGE.matcher(other.description()).matches()) {
                    continue;
                }
                if (MAJOR_CHANGE.matcher(other.description()).matches() && other.timeMs() >= waitAt) {
                    require(false, where + ": 已声明「" + wait.description() + "」（" + waitAt
                        + "ms）后，不得再写主变化「" + other.description() + "」（" + other.timeMs() + "ms）");
                }
            }
        }
    }

    /**
     * composition 里承诺会动的元素必须在 actions 有动作兑现：s3 类缺口让审片要求画面做计划里没有的动作，
     * 镜头怎么补都过不了。旧冻结产物（无 storyGrammarId）跳过，避免恢复旧计划被新规则判死。
     */
    static void validateCompositionCoverage(ShotPlan shot, String storyGrammar, String where) {
        if (storyGrammar == null) {
            return;
        }
        for (String clause : shot.composition().split("[，。、；：,;]")) {
            String head = uncoveredMotionHead(clause, shot.actions());
            require(head == null, where + ": composition 承诺「" + head + "」会动，但 actions 没有对应动作"
                + "——把该元素的动作写进 actions，或从 composition 删掉这个承诺");
        }
    }

    /**
     * composition 里承诺了动作、但 actions 没有兑现的分句：删掉分句，把整片退回重排降为自动修复。
     * 全部分句都被删时返回原文——真无动作的构图交给契约兜底，而不是清成空串。
     *
     * @param composition 镜头构图
     * @param actions     该镜动作
     * @return 去掉未兑现分句后的构图；没有可修的分句时原样返回
     */
    static String stripUncoveredMotion(String composition, List<VisualAction> actions) {
        if (composition == null || composition.isBlank()) {
            return composition;
        }
        List<String> kept = new java.util.ArrayList<>();
        for (String clause : composition.split("[，。、；：,;]")) {
            if (clause.isBlank() || uncoveredMotionHead(clause, actions) == null) {
                if (!clause.isBlank()) {
                    kept.add(clause.strip());
                }
            }
        }
        return kept.isEmpty() ? composition : String.join("，", kept);
    }

    /**
     * 该分句承诺的动作在 actions 里找不到兑现证据时返回元素线索（head），否则返回 null。
     * null 也包括「不是动作承诺」的分句：无动作动词、否定词开头、布局留白、天空 establishing。
     */
    private static String uncoveredMotionHead(String clause, List<VisualAction> actions) {
        int verb = -1;
        String verbWord = null;
        for (String candidate : MOTION_VERBS) {
            int at = clause.indexOf(candidate);
            if (at >= 0 && (verb < 0 || at < verb)) {
                verb = at;
                verbWord = candidate;
            }
        }
        if (verb < 0) {
            return null;
        }
        // 否定/停驻式描述（「纸柱尚未堆叠」「读数带停住不再增长」）是静态铺垫，不是动作承诺。
        String beforeVerb = clause.substring(0, verb);
        if (beforeVerb.endsWith("尚未") || beforeVerb.endsWith("还没") || beforeVerb.endsWith("没有")
            || beforeVerb.endsWith("未") || beforeVerb.endsWith("不") || beforeVerb.contains("停住")
            || beforeVerb.contains("停止") || beforeVerb.contains("不再") || beforeVerb.contains("静止")
            || beforeVerb.contains("保持")) {
            return null;
        }
        // 构图留白（「右侧留出对折空间」）是布局说明；对折/加厚出现在此只描述静态态，不算动作承诺。
        if (beforeVerb.contains("留出") || clause.contains("落位空间") || clause.contains("留白")) {
            return null;
        }
        // 天空/大底establishing 分句里的「亮起/落下」等子串误匹配（如「天空下」），不算本镜动作承诺。
        if ((clause.startsWith("浅灰天空") || clause.startsWith("深灰天空") || clause.startsWith("夜空"))
            && verb > 0) {
            return null;
        }
        // 动词在分句开头（「翻倍台阶已叠成矮塔」「生长出层叠」）：主语是动词之后的名词短语，
        // 或延续上一分句的主语——取动词后 2 字作为元素线索核对 actions。
        String head;
        if (verb == 0) {
            head = clause.length() > verbWord.length() + 2
                ? clause.substring(verbWord.length(), verbWord.length() + 2) : clause;
        } else {
            head = clause.substring(0, verb)
                .split("(在|从|向|往|至|到|由|被|把|让|和|与)", 2)[0].strip();
        }
        if (head.length() < 2) {
            return null;
        }
        String front = head.substring(0, 2);
        String back = head.substring(head.length() - 2);
        boolean covered = actions.stream().anyMatch(action -> action.description() != null
            && (action.description().contains(head) || action.description().contains(front)
                || action.description().contains(back)));
        return covered ? null : head;
    }
}
