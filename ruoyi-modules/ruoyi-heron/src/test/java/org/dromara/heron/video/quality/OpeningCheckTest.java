package org.dromara.heron.video.quality;

import org.dromara.heron.domain.creative.HookPlan;
import org.dromara.heron.domain.creative.VoiceLine;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 开场机检：通过样例逐类覆盖钩子要素，拒绝样例逐闸覆盖并核对意见里的原文引用。 */
class OpeningCheckTest {

    private static final HookPlan CALLOUT = new HookPlan("identity_callout", null, null, null);
    private static final HookPlan COUNTER = new HookPlan("counterintuitive", null, null, null);

    private static List<String> gates(String first, String next) {
        return gates(first, next, null);
    }

    private static List<String> gates(String first, String next, HookPlan hook) {
        return OpeningCheck.check("VoiceScript.l1", first, next, hook).stream().map(ReviewOpinion::gate).toList();
    }

    @Test
    void passesHookedOpenings() {
        assertEquals(List.of(), gates("一张纸对折42次，能碰到月亮。", null), "具体数字");
        assertEquals(List.of(), gates("一亿年前，这里是海。", null), "中文数词 + 量词");
        assertEquals(List.of(), gates("其实鱼不会被淹死。", null), "反常识断言");
        assertEquals(List.of(), gates("灯越亮，你反而越看不清。", null), "冲突对比");
        assertEquals(List.of(), gates("你排的那一队，总是最慢的？", "其实不是你运气差。"), "提问 + 下一句悬念");
        assertEquals(List.of(), gates("排队为什么总是最慢？", "先别怪运气。"), "提问 + 下一句先压住答案");
    }

    @Test
    void calloutCountsOnlyWhenPlanned() {
        assertEquals(List.of(), gates("每天久坐的你，腰先老。", null, CALLOUT), "叙事方案选了点名打法");
        assertEquals(List.of(OpeningCheck.GATE_NO_HOOK), gates("每天久坐的你，腰先老。", null, COUNTER),
            "没选点名打法时，一个「你」不算钩子");
        assertEquals(List.of(OpeningCheck.GATE_NO_HOOK), gates("你是不是也经常熬夜？", "熬夜很常见。", CALLOUT),
            "「你是不是也」式泛问不算点名");
        ReviewOpinion missing = OpeningCheck.check("VoiceScript.l1", "排队是一种常见现象。", null, CALLOUT).getFirst();
        assertTrue(missing.why().contains("identity_callout"), "选了点名却没点名，意见要指回打法");
    }

    @Test
    void rejectsEmptyOpening() {
        assertEquals(List.of(OpeningCheck.GATE_EMPTY), gates("   ", "其实鱼不会被淹死。"));
        assertEquals(List.of(OpeningCheck.GATE_EMPTY), gates(null, null));
    }

    @Test
    void rejectsTooLongOpening() {
        // 有钩子（四十二次），只因超过 3 秒可念字数被拒。
        assertEquals(List.of(OpeningCheck.GATE_TOO_LONG), gates("一张纸只要对折四十二次厚度就能超过地球到月球的距离", null));
    }

    @Test
    void rejectsFillerOpenings() {
        List<ReviewOpinion> greeting = OpeningCheck.check("VoiceScript.l1", "大家好，今天我们来聊聊排队。", null, null);
        assertEquals(List.of(OpeningCheck.GATE_FILLER, OpeningCheck.GATE_NO_HOOK), greeting.stream().map(ReviewOpinion::gate).toList());
        assertEquals("大家好", greeting.getFirst().quote());

        List<ReviewOpinion> standalone = OpeningCheck.check("VoiceScript.l1", "你知道吗？", "排队很常见。", null);
        assertEquals("你知道吗", standalone.getFirst().quote());
        assertTrue(standalone.stream().anyMatch(o -> OpeningCheck.GATE_NO_HOOK.equals(o.gate())), "套话里的问号不算提问钩子");

        List<ReviewOpinion> era = OpeningCheck.check("VoiceScript.l1", "在这个信息爆炸的时代，注意力很贵。", null, null);
        assertTrue(era.stream().anyMatch(o -> OpeningCheck.GATE_FILLER.equals(o.gate()) && "在这个信息爆炸的时代".equals(o.quote())));

        assertTrue(gates("今天我们来聊聊，为什么纸折不到月球？", "答案没那么简单。").contains(OpeningCheck.GATE_FILLER));
    }

    @Test
    void rejectsOpeningsWithoutHook() {
        assertEquals(List.of(OpeningCheck.GATE_NO_HOOK), gates("排队是一种常见现象。", null), "平铺陈述");
        assertEquals(List.of(OpeningCheck.GATE_NO_HOOK), gates("千万别小看排队。", null), "千万不是数字");
        assertEquals(List.of(OpeningCheck.GATE_NO_HOOK), gates("排队为什么这么慢？", "因为收银员少。"), "提问后直接给答案");
        assertEquals(List.of(OpeningCheck.GATE_NO_HOOK), gates("排队为什么这么慢？", null), "提问后没有下一句");
    }

    @Test
    void opinionCarriesGateQuoteReasonAndFix() {
        HookPlan hook = new HookPlan("counterintuitive", null, null, "你排的队总是最慢？");
        ReviewOpinion opinion = OpeningCheck.check("VoiceScript.l1", "排队是一种常见现象。", null, hook).getFirst();
        assertEquals("VoiceScript.l1｜闸：hook_opening_no_hook｜原文：「排队是一种常见现象。」｜为什么："
            + "第一句没有钩子要素：无具体数字、反常识断言、冲突对比或提问｜改成：补一个钩子要素：报出具体数字、说出反常结论，"
            + "或用「不是…而是…」做对比（可从 hookText「你排的队总是最慢？」取主体与数字）", opinion.line());
    }

    @Test
    void requireThrowsStructuredOpinionsAndSkipsShapeErrors() {
        List<VoiceLine> bad = List.of(
            new VoiceLine("l1", "大家好，今天我们来聊聊排队。", "b1", List.of(), null),
            new VoiceLine("l2", "排队很常见。", "b1", List.of(), null));
        HeronBusinessException e = assertThrows(HeronBusinessException.class, () -> OpeningCheck.require(bad, null));
        assertEquals(OpeningCheck.GATE_FILLER, e.getCode());
        assertTrue(e.getMessage().contains("VoiceScript.l1｜闸：hook_opening_filler｜原文：「大家好」"));
        assertTrue(e.getMessage().contains("VoiceScript.l1｜闸：hook_opening_no_hook｜"));

        assertDoesNotThrow(() -> OpeningCheck.require(List.of(), null), "空稿归讲解稿契约判");
        assertDoesNotThrow(() -> OpeningCheck.require(List.of(
            new VoiceLine("l1", "一张纸对折42次，能碰到月亮。", "b1", List.of(), null)), null));
    }

    @Test
    void gatesClassifyAsNarrative() {
        for (String gate : List.of(OpeningCheck.GATE_EMPTY, OpeningCheck.GATE_TOO_LONG, OpeningCheck.GATE_FILLER,
            OpeningCheck.GATE_NO_HOOK)) {
            assertEquals(RepairClassification.NARRATIVE, RepairClassification.fromErrorCode(gate), gate);
        }
    }
}
