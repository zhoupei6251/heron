package org.dromara.heron.video.pipeline;

import org.dromara.heron.domain.creative.BeatAnchor;
import org.dromara.heron.domain.creative.EnergyPoint;
import org.dromara.heron.domain.creative.MusicMap;
import org.dromara.heron.domain.creative.MusicSection;
import org.dromara.heron.domain.creative.ShotPlan;
import org.dromara.heron.domain.creative.SoundCuePlan;
import org.dromara.heron.domain.creative.VisualAction;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 分镜模型常写 3 条以上 soundCues：sanitize 按时间保留最早 2 条，避免整片分镜因音效条数反复重排失败。 */
class StoryboardSoundCueCapRegressionTest {

    @Test
    void sanitizeKeepsAtMostTwoEarliestSoundCues() {
        var music = new MusicMap("test", "local:test", "CC0-1.0", "preview+publish", 120, 60_000,
            List.of(new MusicSection("build", 0, 60_000)),
            List.of(new BeatAnchor("a1", 500, .9), new BeatAnchor("a2", 16_000, .8)),
            List.of(new EnergyPoint(0, .5)));
        var shot = new ShotPlan("s1", 0, 16_000, "钩子", List.of("f1"), List.of("b1"), "从一到二",
            "主体：木块，约占画面宽七成", List.of(new VisualAction(500, "木块变多", null)), "固定", "cut",
            List.of(new SoundCuePlan(9_000, "whoosh"), new SoundCuePlan(500, "impact"),
                new SoundCuePlan(3_000, "whoosh")),
            List.of(), List.of(), "w1", null, List.of("m1"), "照着句子画");

        var sanitized = CreativePlanRepair.sanitize(new ShotPlan[]{shot}, List.of(),
            List.of("whoosh", "impact"), music);

        assertEquals(List.of(500, 3_000),
            sanitized.getFirst().soundCues().stream().map(SoundCuePlan::timeMs).toList());
        assertTrue(shot.soundCues().size() > 2, "契约原始输入仍保留 3 条，由 sanitize 在不丢弃关键音效的前提下归一");
    }
}
