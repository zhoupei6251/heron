package org.dromara.heron.video.pipeline;

import org.dromara.heron.domain.creative.CreativeBrief;
import org.dromara.heron.domain.creative.Evidence;
import org.dromara.heron.domain.creative.Fact;
import org.dromara.heron.domain.creative.KnowledgeBrief;
import org.dromara.heron.domain.creative.NarrationMode;
import org.dromara.heron.domain.creative.ShotPlan;
import org.dromara.heron.domain.creative.Storyboard;
import org.dromara.heron.domain.creative.VideoSpec;
import org.dromara.heron.domain.creative.VoiceLine;
import org.dromara.heron.domain.creative.VoiceTrack;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 讲解模式的时轴契约：句窗平铺、镜头贴句、字幕按句出字。
 *
 * <p>这一层算错不会崩，只会让画面和台词错半拍——最难在真跑里发现的那类问题，所以在这里钉住。
 */
class VoiceTrackTest {

    private static final KnowledgeBrief KNOWLEDGE = new KnowledgeBrief("排队", "为什么总排最慢的队",
        "最快的那条队本来就难轮到你", List.of(new Fact("f1", "三条队里只有一条最快", List.of("e1"))),
        List.of(new Evidence("e1", "manual:test", "三条队里只有一条最快")), List.of());

    private static final List<VoiceLine> SCRIPT = List.of(
        new VoiceLine("l1", "你排的那一队，总是最慢的？", "b1", List.of(), 500),
        new VoiceLine("l2", "先别怪运气，这是概率题。", "b1", List.of("f1"), null),
        new VoiceLine("l3", "只有三分之一。", "b2", List.of("f1"), null));

    @Test
    void layoutTilesSpeechAndPauseIntoContiguousWindows() {
        VoiceTrack track = VoiceTrack.layout("zh-CN-X", "+12%", "narration.mp3", SCRIPT, List.of(2000, 2000, 1500));
        assertEquals(3, track.lines().size());
        assertEquals(0, track.lines().get(0).startMs());
        assertEquals(2000, track.lines().get(0).speechEndMs());
        assertEquals(2500, track.lines().get(0).endMs(), "句后停顿 500ms 计入窗口");
        assertEquals(2500, track.lines().get(1).startMs(), "下一句紧接停顿结束");
        assertEquals(4650, track.lines().get(1).endMs(), "未写停顿取缺省 150ms（2500 + 2000 + 150）");
        assertEquals(4650, track.lines().get(2).startMs());
        assertEquals(6300, track.lines().get(2).endMs(), "4650 + 1500 + 150");
        assertEquals(6300, track.totalMs());
        assertEquals(7800, track.durationMs(), "末句之后另留尾镜 1500ms（6300 + 1500）");
        assertTrue(track.startsLine(2510), "一帧容差内算落在句起点");
        assertFalse(track.startsLine(3000));
    }

    @Test
    void layoutRejectsMissingMeasurement() {
        var error = assertThrows(HeronBusinessException.class,
            () -> VoiceTrack.layout("v", null, "f.mp3", SCRIPT, List.of(2000, 0, 1000)));
        assertTrue(error.getMessage().contains("l2"));
    }

    @Test
    void alignTakesCaptionBeatsAndFactsFromTheSpokenLines() {
        VoiceTrack track = VoiceTrack.layout("v", null, "f.mp3", SCRIPT, List.of(2000, 2000, 1500));
        List<ShotPlan> shots = List.of(shot("s1", 0, 4650), shot("s2", 4650, 7800));
        List<ShotPlan> aligned = CreativeVoiceover.align(shots, track, KNOWLEDGE);

        assertEquals("你排的那一队，总是最慢的？", aligned.get(0).caption(), "字幕取首句原文，不由模型另写");
        assertEquals(List.of("b1"), aligned.get(0).storyBeatRefs());
        assertEquals(List.of("f1"), aligned.get(0).evidenceRefs(), "由覆盖的句子推导事实引用");
        assertEquals("只有三分之一。", aligned.get(1).caption());
        assertEquals(List.of("b2"), aligned.get(1).storyBeatRefs());
    }

    @Test
    void alignRejectsShotStartingOffALine() {
        VoiceTrack track = VoiceTrack.layout("v", null, "f.mp3", SCRIPT, List.of(2000, 2000, 1500));
        var error = assertThrows(HeronBusinessException.class,
            () -> CreativeVoiceover.align(List.of(shot("s1", 1000, 7800)), track, KNOWLEDGE));
        assertTrue(error.getMessage().contains("不在句起点上"), error.getMessage());
        assertTrue(error.getMessage().contains("l1@0ms"), "报错要给出可用的句起点，模型才知道该改到哪");
    }

    @Test
    void subtitlesComeFromSpokenLinesAndStopWhenSpeechStops() {
        VoiceTrack track = VoiceTrack.layout("v", null, "f.mp3", SCRIPT, List.of(2000, 2000, 1500));
        var board = new Storyboard(VideoSpec.VERTICAL_NO_VOICE, List.of(shot("s1", 0, 7800)));
        var cues = JsonMapper.builder().build().readTree(VideoCompositionStage.subtitleJson(CreativeTimeline.vtt(board, track)));
        assertEquals(3, cues.size());
        assertEquals("你排的那一队，总是最慢的？", cues.get(0).path("text").asString());
        assertEquals(2500, cues.get(1).path("startMs").asInt());
        assertEquals(4500, cues.get(1).path("endMs").asInt(), "语音结束即撤字幕（2500 + 2000），句后停顿不留字");
    }

    @Test
    void narrationModePrefersHintThenConfigAndRejectsUnknown() {
        assertEquals(NarrationMode.VOICEOVER, NarrationMode.resolve("voiceover", "music"));
        assertEquals(NarrationMode.MUSIC, NarrationMode.resolve(null, "music"));
        // 没人指定、配置也没锁：交给模型。
        assertEquals(NarrationMode.AUTO, NarrationMode.resolve("", ""));
        assertEquals(NarrationMode.AUTO, NarrationMode.resolve(null, "auto"));
        // 制作单写 auto 不覆盖配置锁定。
        assertEquals(NarrationMode.MUSIC, NarrationMode.resolve("auto", "music"));
        assertTrue(assertThrows(HeronBusinessException.class, () -> NarrationMode.resolve("口播", null))
            .getMessage().contains("只能是 auto、voiceover 或 music"));
    }

    @Test
    void autoModeFollowsTheNarrativeModelsChoice() {
        CreativeBrief spoken = brief("多步因果，讲出来才跟得上");
        CreativeBrief silent = brief(null);
        assertEquals(NarrationMode.VOICEOVER, NarrationMode.decide(NarrationMode.AUTO, spoken));
        assertEquals(NarrationMode.MUSIC, NarrationMode.decide(NarrationMode.AUTO, silent));
        // 锁定时不看模型。
        assertEquals(NarrationMode.MUSIC, NarrationMode.decide(NarrationMode.MUSIC, spoken));
        assertEquals(NarrationMode.VOICEOVER, NarrationMode.decide(NarrationMode.VOICEOVER, silent));
    }

    private static CreativeBrief brief(String narrationReason) {
        return new CreativeBrief("钩子", "误解", "揭示", "策略", "母题", "结尾", 70_000, List.of(),
            narrationReason, "mechanism", "vertical-60-90s", null);
    }

    private static ShotPlan shot(String id, int start, int end) {
        return new ShotPlan(id, start, end, "原因", List.of(), List.of(), "", "构图",
            List.of(new org.dromara.heron.domain.creative.VisualAction(start + 100, "开场就位", null, "enter")),
            "固定", "剪切", List.of(), List.of(), List.of(), "w1");
    }
}
