package org.dromara.heron.service.impl.shared.production;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.dromara.heron.domain.CreativeContracts.*;
import static org.junit.jupiter.api.Assertions.*;

class CreativeReviewTest {

    @Test
    void groupSamplesUseEachShotsActualFilmWindow() {
        var first = shot("s2", 6_100, 10_729);
        var second = shot("s3", 10_729, 15_111);
        var samples = CreativeReview.samples(List.of(first, second), 0, 15_111, 3);
        assertEquals(List.of("s2", "s2", "s2", "s3", "s3", "s3"),
            samples.stream().map(DirectorVisualRework.Sample::shotId).toList());
        assertTrue(samples.subList(0, 3).stream().allMatch(s -> s.atMs() >= 6100 && s.atMs() < 10_729));
        assertTrue(samples.subList(3, 6).stream().allMatch(s -> s.atMs() >= 10_729 && s.atMs() < 15_111));
        var local = CreativeReview.samples(List.of(second), second.startMs(), second.endMs(), 3);
        assertTrue(local.getFirst().frame() < 30);
        assertEquals(local.getFirst().frame() * 1000L / 30 + second.startMs(), local.getFirst().atMs());
    }

    @Test
    void shotSamplingIncludesFramesImmediatelyBeforeAndAfterThePlannedEvent() {
        var shot = CreativeSceneCompilerTest.shot(new org.dromara.heron.domain.CreativeSceneSpec.Action(
            org.dromara.heron.domain.CreativeSceneSpec.Motion.GROW, "seed", 0, 900, 50));
        var times = CreativeReview.shotSamples(shot).stream().map(DirectorVisualRework.Sample::atMs).toList();
        assertTrue(times.contains(6200L));
        assertTrue(times.contains(6800L));
    }

    @Test
    void reviewParsingTakesTheFirstValueWhenTheModelAppendsAnotherObject() {
        var shot = shot("s1", 0, 4000);
        var frames = List.of(new ReviewFrame("s1", 1000));
        String response = """
            {"verdict":"PASS","dimensions":{"visualEvent":88,"composition":86,"continuity":84,"pacing":85},
            "hard":[],"findings":[],"repairTargets":[]}
            {"verdict":"REPAIR","dimensions":{}}
            """;
        assertEquals(Verdict.PASS, CreativeReview.parse("shot", "s1", List.of(shot), Path.of("s1.png"), frames, response).verdict());
    }

    @Test
    void reviewWithoutRepairTargetsStillCounts() {
        var shot = shot("s1", 0, 4000);
        var frames = List.of(new ReviewFrame("s1", 1000));
        String body = """
            {"verdict":"PASS","dimensions":{"visualEvent":86,"composition":84,"continuity":82,"pacing":83},
            "hard":[],"findings":[]}
            """;
        assertEquals(Verdict.PASS, CreativeReview.parse("shot", "s1", List.of(shot), Path.of("s1.png"), frames, body).verdict());
    }

    @Test
    void shotReviewAllowsLowerContinuityThanTheFilmReview() {
        var shot = shot("s1", 0, 4000);
        var frames = List.of(new ReviewFrame("s1", 1000));
        String body = """
            {"verdict":"PASS","dimensions":{"visualEvent":92,"composition":88,"continuity":62,"pacing":88},
            "hard":[],"findings":[],"repairTargets":[]}
            """;
        assertEquals(Verdict.PASS, CreativeReview.parse("shot", "s1", List.of(shot), Path.of("s1.png"), frames, body).verdict());
        // 同一份结论放到整片层面就不成立：整片四项都要 70。
        assertThrows(IllegalArgumentException.class,
            () -> CreativeReview.parse("full-film", "film", List.of(shot), Path.of("film.png"), frames, body));
    }

    @Test
    void groupRepairTargetsMustBelongToTheSampledGroup() {
        var shots = List.of(shot("s2", 6000, 10_000), shot("s3", 10_000, 15_000));
        String response = """
            {"verdict":"REPAIR","dimensions":{"visualEvent":55,"composition":82,"continuity":81,"pacing":76},
            "hard":[],"findings":["s3 的主体一直在原位，改为分裂动作"],"repairTargets":["s3"]}
            """;
        var frames = List.of(new ReviewFrame("s2", 8000), new ReviewFrame("s3", 12_500));
        var report = CreativeReview.parse("shot-group", "g2", shots, Path.of("group-2.png"), frames, response);
        assertEquals(List.of("s3"), report.repairTargets());
        assertEquals(frames, report.samples());
        assertEquals(73.5, report.score());
        assertThrows(IllegalArgumentException.class, () -> CreativeReview.parse("shot-group", "g2", shots,
            Path.of("group-2.png"), frames, response.replace("[\"s3\"]", "[\"s1\"]")));
        assertThrows(IllegalArgumentException.class, () -> CreativeReview.parse("shot-group", "g2", shots,
            Path.of("group-2.png"), frames, response.replace("REPAIR", "PASS")));
    }

    private static ShotPlan shot(String id, int start, int end) {
        return new ShotPlan(id, start, end, "测试", List.of(), List.of(), "字幕", "构图", List.of(),
            "固定", "cut", List.of(), List.of(), List.of(), "w1");
    }
}
