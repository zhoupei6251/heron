package org.dromara.heron.video.director;

import org.dromara.heron.domain.creative.CreativeBrief;
import org.dromara.heron.domain.creative.Evidence;
import org.dromara.heron.domain.creative.Fact;
import org.dromara.heron.domain.creative.HookPlan;
import org.dromara.heron.domain.creative.HookScore;
import org.dromara.heron.domain.creative.KnowledgeBrief;
import org.dromara.heron.domain.creative.StoryBeat;
import org.dromara.heron.domain.creative.VoiceLine;
import org.dromara.heron.domain.creative.VoiceScript;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.video.quality.OpeningCheck;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 讲解稿契约单测：在烧 TTS 之前拒掉念不顺、不合事实或接不上叙事的稿子。
 */
class VoiceScriptContractTest {

    private static final KnowledgeBrief KNOWLEDGE = new KnowledgeBrief("排队", "为什么总排最慢的队",
        "最快的那条队本来就难轮到你",
        List.of(
            new Fact("f1", "假设超市开了 3 条队，你排其中一条", List.of("e1")),
            new Fact("f2", "你排的队恰好最快的概率只有 33.3%", List.of("e1")),
            new Fact("f3", "2019 年某研究证实排队体验与等待感倒挂", List.of("e1"))),
        List.of(new Evidence("e1", "manual:test", "排队模型数据")), List.of());

    private static final HookPlan HOOK = new HookPlan("identity_callout",
        "三条队伍并排，观众这一队不动，隔壁在往前走", "为什么最快的那条永远不是自己这一条",
        "你排的那一队，是不是总是最慢的？", new HookScore(4, 5, 4, 4, 4));

    private static final CreativeBrief BRIEF = new CreativeBrief(
        "排队常识", "运气不好", "概率对称", "从常识误区推到数学事实", "三条并排队列",
        "下次别急着换队", 75000,
        List.of(new StoryBeat("b1", "抛出困惑", "认同"), new StoryBeat("b2", "数学推导", "恍然")),
        null, "mechanism", "vertical-60-90s", HOOK);

    private static List<VoiceLine> goodLines() {
        return List.of(
            new VoiceLine("l1", "你排的那一队，是不是总是最慢的？", "b1", List.of(), 500),
            new VoiceLine("l2", "先别怪运气，这是一道被误解了很久的概率题。", "b1", List.of(), null),
            new VoiceLine("l3", "假设超市今天开了 3 条队，你只排其中一条。", "b1", List.of("f1"), null),
            new VoiceLine("l4", "另外两条队伍里，只要有一条速度比你更快，", "b1", List.of(), null),
            new VoiceLine("l5", "你立刻就会觉得：自己今天又排错了队。", "b1", List.of(), null),
            new VoiceLine("l6", "那你的队伍恰好最快的机会到底有多大？", "b2", List.of(), 600),
            new VoiceLine("l7", "其实根据简单的排列，概率只有 33.3%。", "b2", List.of("f2"), null),
            new VoiceLine("l8", "剩下三分之二的绝大多数时间里，你都在看着旁边的队伍往前走。", "b2", List.of(), null),
            new VoiceLine("l9", "所以不是你的运气格外差，是数学规律本来就决定了你大概率会慢。", "b2", List.of(), null),
            new VoiceLine("l10", "下次再去超市排队，先别着急跟着大家换队——", "b2", List.of(), null),
            new VoiceLine("l11", "你眼里看到的落后，本来就是一比二的必然现象。", "b2", List.of(), null));
    }

    @Test
    void goodScriptPasses() {
        VoiceScript script = new VoiceScript(goodLines());
        assertTrue(script.totalChars() >= VoiceScriptContract.MIN_TOTAL_CHARS, "全稿 " + script.totalChars() + " 字");
        assertDoesNotThrow(() -> VoiceScriptContract.validate(KNOWLEDGE, BRIEF, script));
    }

    @Test
    void rejectsEmptyOpeningGreetings() {
        List<VoiceLine> lines = new ArrayList<>(goodLines());
        lines.set(0, new VoiceLine("l1", "大家好，今天我们来聊一聊排队。", "b1", List.of(), null));
        var error = assertThrows(HeronBusinessException.class,
            () -> VoiceScriptContract.validate(KNOWLEDGE, BRIEF, new VoiceScript(lines)));
        assertEquals(OpeningCheck.GATE_FILLER, error.getCode());
        assertTrue(error.getMessage().contains("VoiceScript.l1｜闸：hook_opening_filler｜原文：「大家好」"), error.getMessage());
    }

    @Test
    void rejectsHookMismatch() {
        List<VoiceLine> lines = new ArrayList<>(goodLines());
        lines.set(0, new VoiceLine("l1", "飞机为什么很少在夜间降落？", "b1", List.of(), 500));
        var error = assertThrows(HeronBusinessException.class,
            () -> VoiceScriptContract.validate(KNOWLEDGE, BRIEF, new VoiceScript(lines)));
        assertEquals(VoiceScriptContract.CODE_HOOK_MISMATCH, error.getCode());
    }

    @Test
    void rejectsUnfrozenNumberOrYear() {
        List<VoiceLine> lines = new ArrayList<>(goodLines());
        lines.set(1, new VoiceLine("l2", "2024 年的数据显示，这是一道概率题。", "b1", List.of(), null));
        var error = assertThrows(HeronBusinessException.class,
            () -> VoiceScriptContract.validate(KNOWLEDGE, BRIEF, new VoiceScript(lines)));
        assertEquals(VoiceScriptContract.CODE_UNFROZEN_CLAIM, error.getCode());
        assertTrue(error.getMessage().contains("2024"));
    }

    @Test
    void rejectsUncoveredBeat() {
        // 全部都归到 b1，b2 没人讲
        List<VoiceLine> lines = goodLines().stream()
            .map(l -> new VoiceLine(l.id(), l.text(), "b1", l.factRefs(), l.pauseAfterMs())).toList();
        var error = assertThrows(HeronBusinessException.class,
            () -> VoiceScriptContract.validate(KNOWLEDGE, BRIEF, new VoiceScript(lines)));
        assertEquals(VoiceScriptContract.CODE_BEAT_UNCOVERED, error.getCode());
    }
}
