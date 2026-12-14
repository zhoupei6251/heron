package org.dromara.heron.video.pipeline;

import org.dromara.heron.domain.creative.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

import static org.dromara.heron.domain.creative.CreativeContracts.*;
import static org.junit.jupiter.api.Assertions.*;

/** 情绪曲线：只出警告，不抛错——一次字幕超长毁掉整条产线的教训。 */
class CreativeArcTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static List<StoryBeat> beats(Double... intensity) {
        List<StoryBeat> out = new ArrayList<>();
        for (int i = 0; i < intensity.length; i++) {
            out.add(new StoryBeat("b" + (i + 1), "p", "e", intensity[i]));
        }
        return out;
    }

    private static String joined(List<String> warnings) {
        return String.join("\n", warnings);
    }

    @Test
    void healthyArcHasNoWarnings() {
        assertEquals(List.of(), arcWarnings(beats(.35, .55, .72, 1.0, .3)));
    }

    @Test
    void legacyBeatsWithoutIntensityAreSkipped() {
        assertEquals(List.of(), arcWarnings(List.of(new StoryBeat("b1", "p", "e"), new StoryBeat("b2", "p", "e"))));
    }

    @Test
    void flatArcIsCalledOutByRule() {
        String text = joined(arcWarnings(beats(.5, .5, .5, .5)));
        assertTrue(text.contains("振幅"), text);
        assertTrue(text.contains("高潮位置"), text);
    }

    @Test
    void peakOnTheFirstBeatIsFlagged() {
        String text = joined(arcWarnings(beats(1.0, .5, .4, .3, .2)));
        assertTrue(text.contains("高潮位置") && text.contains("b1"), text);
    }

    @Test
    void peakInTheFirstHalfIsFlagged() {
        String text = joined(arcWarnings(beats(.2, .9, .5, .4, .3)));
        assertTrue(text.contains("高潮位置") && text.contains("b2"), text);
    }

    @Test
    void endingThatNeverSettlesIsFlagged() {
        String text = joined(arcWarnings(beats(.3, .5, .7, .8, 1.0)));
        assertTrue(text.contains("收束") && text.contains("b5"), text);
        assertFalse(text.contains("高潮位置"), text);
    }

    @Test
    void tooFewBeatsCannotDrawACurve() {
        assertTrue(joined(arcWarnings(beats(.2, .9))).contains("拍数"));
    }

    @Test
    void outOfRangeAndMissingValuesAreReportedNotThrown() {
        assertTrue(joined(arcWarnings(beats(.2, .5, 1.4, .9, .1))).contains("越界"));
        assertTrue(joined(arcWarnings(beats(.2, null, .8, .3))).contains("b2"));
    }

    @Test
    void oldAndNewBeatJsonBothRead() throws Exception {
        StoryBeat old = JSON.readValue("{\"id\":\"b1\",\"purpose\":\"p\",\"audienceEmotion\":\"e\"}", StoryBeat.class);
        assertNull(old.intensity());
        StoryBeat current = JSON.readValue(
            "{\"id\":\"b1\",\"purpose\":\"p\",\"audienceEmotion\":\"e\",\"intensity\":0.72}", StoryBeat.class);
        assertEquals(.72, current.intensity());
    }

    @Test
    void badArcNeverFailsValidation() {
        var knowledge = new KnowledgeBrief("复利", "何为复利？", "收益重新投入",
            List.of(new Fact("f1", "收益重新投入本金", List.of("e1"))),
            List.of(new Evidence("e1", "https://example.org/compound", "每期收益重新投入本金")), List.of());
        var brief = new CreativeBrief("本金会长大吗？", "只看每期利率", "收益也会生利息", "先展示翻倍，再解释机制",
            "滚雪球", "拉远揭示", 60_000, List.of(new StoryBeat("b1", "解释累积", "惊讶", .5)), null);
        var visual = new VisualBible("冬日纪实", List.of("雪球"), "暖白和墨蓝", "本地黑体", "雪粉", "侧逆光", "拉远",
            "加速滚动", "底部保留字幕安全区", "同一雪坡",
            List.of(new World("w1", "雪坡清晨", "#0d1520 / #f2ede4 / #e0563f", "侧逆光", "雪粉", "安静")),
            List.of(), List.of());
        var music = new MusicMap("test-track", "local:test-track", "CC0-1.0", "preview+publish", 120, 60_000,
            List.of(new MusicSection("all", 0, 60_000)), List.of(new BeatAnchor("a1", 500, .8)),
            List.of(new EnergyPoint(0, .4)));
        var shot = new ShotPlan("s1", 0, 60_000, "理解累积", List.of("f1"), List.of("b1"), "收益也会生利息", "雪球在坡中间",
            List.of(new VisualAction(500, "雪球变大", "a1")), "拉远", "match cut", List.of(), List.of(), List.of(), "w1");
        assertEquals(1, arcWarnings(brief.storyBeats()).size());
        assertDoesNotThrow(() -> validate(knowledge, brief, visual, music,
            new Storyboard(VideoSpec.VERTICAL_NO_VOICE, List.of(shot))));
    }
}
