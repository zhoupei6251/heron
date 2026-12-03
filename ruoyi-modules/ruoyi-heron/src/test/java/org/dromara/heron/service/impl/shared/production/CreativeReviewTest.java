package org.dromara.heron.service.impl.shared.production;

import org.dromara.heron.domain.HeronBusinessException;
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
    void shotSamplingShowsEarlyLandingAndLaterChoiceEvenWhenItEndsInAHold() {
        var shot = new ShotPlan("s1", 0, 3_762, "让观众选择", List.of(), List.of(), "选哪一个", "双盘天平",
            List.of(new VisualAction(848, "砝码落盘并回弹", null), new VisualAction(2_438, "弹出选项", null),
                new VisualAction(3_400, "停住等待选择", null)), "固定", "cut", List.of(), List.of(), List.of(), "w1");

        var times = CreativeReview.shotSamples(shot).stream().map(DirectorVisualRework.Sample::atMs).toList();
        assertTrue(times.stream().anyMatch(at -> Math.abs(at - 1_248) <= 34), "缺落盘后帧：" + times);
        assertTrue(times.stream().anyMatch(at -> Math.abs(at - 2_838) <= 34), "缺选项出现后帧：" + times);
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
    void shotSamplingDoesNotRepeatTheSamePictureWhenTheEventFrameCollides() {
        // 数学 s2 的真实时序：3715ms 的镜头，均匀取样第 3 点与「动作后 400ms」只差 2 帧。
        var shot = new ShotPlan("s2", 4296, 8011, "展示增长", List.of(), List.of(), "字幕", "构图",
            List.of(new VisualAction(4296, "开场", null), new VisualAction(6954, "刻度推进", null)),
            "固定", "cut", List.of(), List.of(), List.of(), "w1");
        var frames = CreativeReview.shotSamples(shot).stream().map(DirectorVisualRework.Sample::frame).toList();
        long minGap = 15;
        for (int i = 1; i < frames.size(); i++) {
            assertTrue(frames.get(i) - frames.get(i - 1) >= minGap,
                "第 " + i + " 对取样帧相距 " + (frames.get(i) - frames.get(i - 1)) + " 帧：" + frames);
        }
        // 事件前后两帧仍然保留：动作 −200ms 与 +400ms 是审片最该看的位置。
        int eventFrame = (6954 - 4296) * 30 / 1000;
        assertTrue(frames.stream().anyMatch(frame -> Math.abs(frame - (eventFrame - 6)) <= 3), "缺动作前帧：" + frames);
        assertTrue(frames.stream().anyMatch(frame -> Math.abs(frame - (eventFrame + 12)) <= 3), "缺动作后帧：" + frames);
    }

    @Test
    void reviewRetriesWhenTheReviewerReturnsInvalidJson() {
        String broken = """
            {"verdict":"REPAIR","dimensions":{"visualEvent":55,"composition":82,"continuity":81,"pacing":76},
            "hard":[],"findings":["主体过小"] "repairTargets":[]}
            """;
        String valid = """
            {"verdict":"REPAIR","dimensions":{"visualEvent":55,"composition":82,"continuity":81,"pacing":76},
            "hard":[],"findings":["s1｜看到：主体缩在大片空处｜改成：放大到画面一半｜保留：世界色板"]}
            """;
        var reviewer = org.mockito.Mockito.mock(org.dromara.heron.service.impl.shared.quality.QualityReviewer.class); org.mockito.Mockito.when(reviewer.arbitrateWithJev(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString())).thenReturn(Boolean.TRUE);
        org.mockito.Mockito.when(reviewer.reviewCreativeFrames(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(Path.class)))
            .thenReturn(broken).thenReturn(broken).thenReturn(valid);
        var scenes = new CreativeScenes(null, reviewer, null, null, null);
        var report = scenes.reviewWithRetry(null, "shot", "s1", List.of(shot("s1", 0, 4000)),
            Path.of("s1.png"), List.of(new ReviewFrame("s1", 1000)), "{}");
        assertEquals(Verdict.REPAIR, report.verdict());
        org.mockito.Mockito.verify(reviewer, org.mockito.Mockito.times(3))
            .reviewCreativeFrames(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any(Path.class));
    }

    @Test
    void reviewGivesUpAfterRetryBudgetAndStillThrowsTheInvalidConclusion() {
        String broken = """
            {"verdict":"REPAIR","dimensions":{"visualEvent":55,"composition":82,"continuity":81,"pacing":76},
            "hard":[],"findings":["主体过小"] "repairTargets":[]}
            """;
        var reviewer = org.mockito.Mockito.mock(org.dromara.heron.service.impl.shared.quality.QualityReviewer.class); org.mockito.Mockito.when(reviewer.arbitrateWithJev(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString())).thenReturn(Boolean.TRUE);
        org.mockito.Mockito.when(reviewer.reviewCreativeFrames(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(Path.class)))
            .thenReturn(broken);
        var scenes = new CreativeScenes(null, reviewer, null, null, null);
        var e = assertThrows(HeronBusinessException.class, () -> scenes.reviewWithRetry(null, "shot", "s1",
            List.of(shot("s1", 0, 4000)), Path.of("s1.png"), List.of(), "{}"));
        assertEquals("creative_review_invalid", e.getCode());
    }

    @Test
    void openingRepairWithoutTargetsDerivesThemFromFindingText() {
        // 10 轮回放实测：评委给 REPAIR 只写意见不点名镜头，返工循环直接中止。
        // 意见里写了 s10 时不能误匹配成 s1（镜头号是前缀关系）；行格式的首个 shotId 直接进 targets。
        var shots = List.of(shot("s1", 0, 4_000), shot("s10", 4_000, 8_000));
        var frames = List.of(new ReviewFrame("s1", 1_000));
        String both = """
            {"verdict":"REPAIR","dimensions":{"visualEvent":60,"composition":82,"continuity":81,"pacing":76},
            "hard":[],"findings":[
              "s1｜看到：沙流几乎不变｜改成：让沙流持续推进｜保留：世界与母题",
              "s10｜看到：轮廓漂移｜改成：按 s1 的母题画法复刻｜保留：世界与动作时序"]}
            """;
        assertEquals(List.of("s1", "s10"), CreativeReview
            .parse("opening", "opening", shots, Path.of("opening.png"), frames, both).repairTargets());
        String onlyTen = """
            {"verdict":"REPAIR","dimensions":{"visualEvent":60,"composition":82,"continuity":81,"pacing":76},
            "hard":[],"findings":["s10｜看到：轮廓漂移｜改成：按 s1 的母题画法复刻｜保留：世界与动作时序"]}
            """;
        assertEquals(List.of("s10"), CreativeReview
            .parse("opening", "opening", shots, Path.of("opening.png"), frames, onlyTen).repairTargets());
    }

    @Test
    void groupRepairTargetsMustBelongToTheSampledGroup() {
        var shots = List.of(shot("s2", 6000, 10_000), shot("s3", 10_000, 15_000));
        String response = """
            {"verdict":"REPAIR","dimensions":{"visualEvent":55,"composition":82,"continuity":81,"pacing":76},
            "hard":[],"findings":["s3｜看到：主体一直在原位｜改成：做分裂动作｜保留：世界与母题"],"repairTargets":["s3"]}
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

    @Test
    void repairFindingMustBeALocatableSingleLineWithSeenAndFix() {
        var shots = List.of(shot("s2", 6000, 10_000), shot("s3", 10_000, 15_000));
        var frames = List.of(new ReviewFrame("s2", 8_000), new ReviewFrame("s3", 12_500));
        String good = """
            {"verdict":"REPAIR","dimensions":{"visualEvent":55,"composition":82,"continuity":81,"pacing":76},
            "hard":[],"findings":["s3｜看到：主体停在原位｜改成：做分裂动作｜保留：世界与母题"],"repairTargets":["s3"]}
            """;
        var report = CreativeReview.parse("shot-group", "g2", shots, Path.of("group-2.png"), frames, good);
        assertEquals(List.of("s3"), report.repairTargets());

        // 缺镜头定位：意见无法落到任何一镜。
        assertThrows(IllegalArgumentException.class, () -> CreativeReview.parse("shot-group", "g2", shots,
            Path.of("group-2.png"), frames, good.replace("s3｜看到：主体停在原位｜", "看到主体停在原位｜")));
        // 只写看到、不写改法：返工不知道往哪改。
        assertThrows(IllegalArgumentException.class, () -> CreativeReview.parse("shot-group", "g2", shots,
            Path.of("group-2.png"), frames, good.replace("｜改成：做分裂动作", "")));
        // 定位到本组之外的镜头：重拍目标与意见对不上。
        assertThrows(IllegalArgumentException.class, () -> CreativeReview.parse("shot-group", "g2", shots,
            Path.of("group-2.png"), frames, good.replace("s3｜看到", "s9｜看到")));
    }

    @Test
    void openingRepairWithoutNamedTargetsIsParseFailureNotPass() {
        var shots = List.of(shot("s1", 0, 4000), shot("s2", 4000, 8000));
        var frames = List.of(new ReviewFrame("s1", 1000), new ReviewFrame("s2", 6000));
        String response = """
            {"verdict":"REPAIR","dimensions":{"visualEvent":60,"composition":82,"continuity":81,"pacing":76},
            "hard":[],"findings":["看到：沙流几乎不变｜改成：让沙流持续推进｜保留：世界与母题"]}
            """;
        assertThrows(IllegalArgumentException.class,
            () -> CreativeReview.parse("opening", "opening", shots, Path.of("opening.png"), frames, response));
    }

    @Test
    void fullFilmReviewMayNameAShotOutsideTheSparseSamples() {
        // 第 14 跑：整片取样稀疏，意见点名 s2 但 s2 不在 samples，整份结论被判不合法、失败关闭。
        var shots = List.of(shot("s1", 0, 4_000), shot("s2", 4_000, 8_000), shot("s3", 8_000, 12_000));
        var frames = List.of(new ReviewFrame("s1", 1_000), new ReviewFrame("s3", 9_000));
        String response = """
            {"verdict":"REPAIR","dimensions":{"visualEvent":60,"composition":82,"continuity":81,"pacing":76},
            "hard":[],"findings":["s2｜看到：右盘沉入暗部不可辨｜改成：抬高轮廓光｜保留：暗场对比"]}
            """;
        var report = CreativeReview.parse("full-film", "film", shots, Path.of("film.png"), frames, response);
        assertEquals(Verdict.REPAIR, report.verdict());
        assertEquals("s2", report.findings().getFirst().affectedShotId());
        // 不存在的镜头仍然拒绝。
        assertThrows(IllegalArgumentException.class, () -> CreativeReview.parse("full-film", "film", shots,
            Path.of("film.png"), frames, response.replace("s2｜看到", "s9｜看到")));
    }

    @Test
    void rejectFindingsAreNotForcedIntoTheRepairFormat() {
        var shots = List.of(shot("s1", 0, 4000));
        String response = """
            {"verdict":"REJECT","dimensions":{"visualEvent":60,"composition":82,"continuity":81,"pacing":76},
            "hard":["无证据的事实声明"],"findings":[]}
            """;
        assertEquals(Verdict.REJECT, CreativeReview.parse("shot", "s1", shots, Path.of("s1.png"),
            List.of(new ReviewFrame("s1", 1000)), response).verdict());
    }

    private static ShotPlan shot(String id, int start, int end) {
        return new ShotPlan(id, start, end, "测试", List.of(), List.of(), "字幕", "构图", List.of(),
            "固定", "cut", List.of(), List.of(), List.of(), "w1");
    }
}
