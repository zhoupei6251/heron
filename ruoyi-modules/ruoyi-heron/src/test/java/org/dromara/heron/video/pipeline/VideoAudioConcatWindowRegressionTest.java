package org.dromara.heron.video.pipeline;

import org.dromara.heron.domain.creative.VoiceLine;
import org.dromara.heron.domain.creative.VoiceTrack;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 回归：真实 video run 的 20 句旁白明明逐句累计 80.4 秒，拼轨后实测 775 秒触发 news_audio_failed。
 * 根因是每句 apad 用累计 endMs（如第 2 句 4.650s）而不是本句窗口长度 endMs-startMs（2.150s）。
 */
class VideoAudioConcatWindowRegressionTest {

    @Test
    void eachLineIsPaddedToItsOwnWindowNotCumulativeEnd() {
        var script = List.of(
            new VoiceLine("l1", "第一句台词测试。", "b1", List.of(), 500),
            new VoiceLine("l2", "第二句台词测试。", "b1", List.of(), null),
            new VoiceLine("l3", "第三句台词测试。", "b2", List.of(), null));
        VoiceTrack track = VoiceTrack.layout("zh-CN-X", "+12%", "narration.mp3", script, List.of(2000, 2000, 1500));

        String filter = VideoAudioStage.concatFilter(track);

        assertTrue(filter.contains("2.500[a0];"), filter);
        assertTrue(filter.contains("2.150[a1];"), filter);
        assertTrue(filter.contains("1.650[a2];"), filter);
    }
}
