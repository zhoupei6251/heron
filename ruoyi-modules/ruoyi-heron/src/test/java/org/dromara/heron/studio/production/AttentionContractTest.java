package org.dromara.heron.studio.production;

import org.dromara.heron.domain.CreativeSceneSpec;
import org.dromara.heron.domain.CreativeContracts.HookPlan;
import org.dromara.heron.domain.CreativeContracts.HookPlan.HookScore;
import org.dromara.heron.domain.CreativeContracts.ShotPlan;
import org.dromara.heron.domain.CreativeContracts.VisualAction;
import org.dromara.heron.studio.media.CoverBrief;
import org.dromara.heron.studio.quality.RepairClassification;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 跨对象注意力契约黄金样例：正例不被同一检查误杀，负例必须被对应检查击中。
 * 纯确定性核验，不启动 Spring、不连库、不调模型、不渲染。
 */
class AttentionContractTest {

    private static ShotPlan shot(String caption, String composition, List<VisualAction> actions) {
        var scene = new CreativeSceneSpec(CreativeSceneSpec.Light.SIDE, List.of(), List.of());
        return new ShotPlan("s1", 0, 6000, caption, List.of(), List.of(), caption, composition,
            actions, "固定", "cut", List.of(), List.of(), List.of(), "w1", scene);
    }

    private static HookPlan hook(String promise, String hookText, HookScore score) {
        return new HookPlan("visual_spectacle", promise, "时间去了哪里", hookText, score);
    }

    private static HookScore score(int value) {
        return new HookScore(value, value, value, value, value);
    }

    @Test
    void positive_promiseDeliveredInCaptionCompositionAndActions_isNotRejected() {
        var plan = hook("沙漏在桌面上翻转", "一块沙漏翻转，时间却停住了", score(4));
        var shots = List.of(shot("沙漏在桌面上翻转倒下", "沙漏居中特写",
            List.of(new VisualAction(600, "沙漏持续翻转", null))));

        var result = AttentionContract.check(plan, shots, null);

        assertTrue(result.passed(), "正例不应被误杀：" + result.reasons());
        assertNull(result.code());
        assertNull(result.category());
    }

    @Test
    void negative_promiseSubjectMissingInCaption_isRejected() {
        // 承诺主体「蛋糕」没有出现在任何首镜字幕里：字幕讲的是沙子。
        var plan = hook("蛋糕被刀切开", "这块蛋糕去了哪里", score(4));
        var shots = List.of(shot("沙子在桌面上流失", "沙堆居中",
            List.of(new VisualAction(600, "沙子流失", null))));

        var result = AttentionContract.check(plan, shots, null);

        assertTrue(result.rejected());
        assertEquals(AttentionContract.CODE_PROMISE_SUBJECT_MISSING, result.code());
        assertEquals(RepairClassification.NARRATIVE, result.category());
    }

    @Test
    void negative_subtitleHasMotionButNoSubject_isRejected() {
        // 字幕/动作都在写「指针转动」，但承诺主体「手表」始终没出现。
        var plan = hook("手表停在三点整", "手表为什么不走了", score(4));
        var shots = List.of(shot("指针快速转动不停", "圆形表盘居中",
            List.of(new VisualAction(600, "指针来回转动", null))));

        var result = AttentionContract.check(plan, shots, null);

        assertTrue(result.rejected());
        assertTrue(result.reasons().stream().anyMatch(reason -> reason.contains("主体")));
        assertTrue(result.checks().stream().noneMatch(AttentionContract.Check::passed)
            || result.code().equals(AttentionContract.CODE_PROMISE_SUBJECT_MISSING));
    }

    @Test
    void negative_highHookScoreWithoutOpeningSubject_isStillRejected() {
        // 自评分满分是启发式信号：首镜没有对应主体，分数再高也不能判 PASS。
        var plan = hook("硬币被抛向空中", "硬币落在哪一面", score(5));
        var shots = List.of(shot("纸片在空中飘落", "纸片居中",
            List.of(new VisualAction(600, "纸片飘落", null))));

        var result = AttentionContract.check(plan, shots, null);

        assertTrue(result.rejected(), "HookScore 满分不能单独放行");
        assertEquals(25, result.hookScoreTotal());
        assertTrue(result.scoreHeuristicOnly());
        assertNotEquals(RepairClassification.MODEL, result.category(), "模型评分高不是 MODEL 类失败");
    }

    @Test
    void negative_coverHeadlineMismatched_isRejectedEvenWhenThreeVariantsGenerated() {
        // 三版封面都生成、variants=3，但主文案与钩子/首镜主体不一致，不能算通过。
        var plan = hook("沙漏在桌面上翻转", "一块沙漏翻转，时间却停住了", score(4));
        var shots = List.of(shot("沙漏在桌面上翻转倒下", "沙漏居中特写",
            List.of(new VisualAction(600, "沙漏持续翻转", null))));
        var cover = new CoverBrief("沙漠里的绿洲", "对照", 3, 0, "三版候选");

        var result = AttentionContract.check(plan, shots, cover);

        assertTrue(result.rejected());
        assertEquals(AttentionContract.CODE_COVER_MISMATCH, result.code());
        assertEquals(RepairClassification.VISUAL, result.category());
    }

    @Test
    void positive_coverHeadlineSharesSubjectWithHook_isAccepted() {
        var plan = hook("沙漏在桌面上翻转", "一块沙漏翻转，时间却停住了", score(4));
        var shots = List.of(shot("沙漏在桌面上翻转倒下", "沙漏居中特写",
            List.of(new VisualAction(600, "沙漏持续翻转", null))));
        var cover = new CoverBrief("沙漏为什么停不下来", "对照", 3, 1, "主文案与钩子同主体");

        var result = AttentionContract.check(plan, shots, cover);

        assertTrue(result.passed(), "封面与钩子同主体应放行：" + result.reasons());
    }

    @Test
    void legacy_nullHookPlan_keepsOldCompatibilityAndPasses() {
        // 旧冻结产物没有 HookPlan：不启用本硬门，直接放行，与改造前语义一致。
        var shots = List.of(shot("沙子在桌面上流失", "沙堆居中",
            List.of(new VisualAction(600, "沙子流失", null))));

        var result = AttentionContract.check(null, shots, null);

        assertTrue(result.passed());
        assertNull(result.code());
        assertEquals(0, result.hookScoreTotal());
    }

    @Test
    void hookTextNumberMismatch_isContradictionRejection() {
        // 钩子说「3 个」，首镜字幕没有同一数字：数字口径矛盾。
        var plan = hook("三块积木依次叠起", "3 块积木能叠多高", score(3));
        var shots = List.of(shot("积木逐块往上堆", "积木居中",
            List.of(new VisualAction(600, "积木堆叠", null))));

        var result = AttentionContract.check(plan, shots, null);

        assertTrue(result.rejected());
        assertEquals(AttentionContract.CODE_HOOK_TEXT_CONTRADICTION, result.code());
        assertEquals(RepairClassification.NARRATIVE, result.category());
    }
}
