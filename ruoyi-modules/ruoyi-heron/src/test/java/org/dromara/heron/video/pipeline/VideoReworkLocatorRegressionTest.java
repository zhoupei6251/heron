package org.dromara.heron.video.pipeline;

import org.dromara.heron.domain.creative.QualityFinding;
import org.dromara.heron.domain.creative.QualityReport;
import org.dromara.heron.domain.creative.ReviewFrame;
import org.dromara.heron.domain.creative.ShotPlan;
import org.dromara.heron.domain.creative.Verdict;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 返工意见可选镜头内时间码 atSec：解析、越界拒收、旧格式兼容与复审追加取样帧。 */
class VideoReworkLocatorRegressionTest {

    private static final String TEMPLATE = """
        {"verdict":"REPAIR","dimensions":{"visualEvent":55,"composition":82,"continuity":81,"pacing":76},
        "hard":[],"findings":["%s｜看到：主体停在原位｜改成：做分裂动作｜保留：世界与母题"],"repairTargets":["s3"]}
        """;

    @Test
    void atSecFindingBindsToTheShotAndKeepsTheRawText() {
        var shots = List.of(shot("s2", 6_000, 10_000), shot("s3", 10_000, 15_000));
        var frames = List.of(new ReviewFrame("s2", 8_000), new ReviewFrame("s3", 12_500));
        var report = CreativeReview.parse("shot-group", "g2", shots, Path.of("group-2.png"), frames,
            TEMPLATE.formatted("s3@2.5"));
        assertEquals(Verdict.REPAIR, report.verdict());
        assertEquals("s3", report.findings().getFirst().affectedShotId());
        assertTrue(report.findings().getFirst().description().startsWith("s3@2.5｜看到"));
    }

    @Test
    void atSecBeyondShotDurationOrMalformedIsRejected() {
        var shots = List.of(shot("s3", 10_000, 15_000));
        var frames = List.of(new ReviewFrame("s3", 12_500));
        Path sheet = Path.of("group.png");
        // 镜头时长 5 秒：6.0 越界，负数与字母不是时间码，都按结论不合法拒收，交调用方重问。
        assertThrows(IllegalArgumentException.class, () -> CreativeReview.parse("shot-group", "g1", shots, sheet,
            frames, TEMPLATE.formatted("s3@6.0")));
        assertThrows(IllegalArgumentException.class, () -> CreativeReview.parse("shot-group", "g1", shots, sheet,
            frames, TEMPLATE.formatted("s3@-1")));
        assertThrows(IllegalArgumentException.class, () -> CreativeReview.parse("shot-group", "g1", shots, sheet,
            frames, TEMPLATE.formatted("s3@abc")));
        // 恰好等于镜头时长、以及旧的无 atSec 写法都仍合法。
        assertEquals(Verdict.REPAIR, CreativeReview.parse("shot-group", "g1", shots, sheet, frames,
            TEMPLATE.formatted("s3@5.0")).verdict());
        assertEquals("s3", CreativeReview.parse("shot-group", "g1", shots, sheet, frames,
            TEMPLATE.formatted("s3")).findings().getFirst().affectedShotId());
    }

    @Test
    void openingTargetsAreDerivedFromAtSecFindings() {
        var shots = List.of(shot("s1", 0, 4_000), shot("s10", 4_000, 8_000));
        var frames = List.of(new ReviewFrame("s1", 1_000));
        String both = """
            {"verdict":"REPAIR","dimensions":{"visualEvent":60,"composition":82,"continuity":81,"pacing":76},
            "hard":[],"findings":[
              "s1@1.2｜看到：沙流几乎不变｜改成：让沙流持续推进｜保留：世界与母题",
              "s10@0.5｜看到：轮廓漂移｜改成：按 s1 的母题画法复刻｜保留：世界与动作时序"]}
            """;
        assertEquals(List.of("s1", "s10"), CreativeReview.parse("opening", "opening", shots,
            Path.of("opening.png"), frames, both).repairTargets());
    }

    @Test
    void withFindingTimesAddsTheReportedMomentWithoutDuplicates() {
        var shots = List.of(shot("s2", 6_000, 10_000));
        var samples = List.of(new DirectorVisualRework.Sample(180, 6_000, "s2"),
            new DirectorVisualRework.Sample(240, 8_000, "s2"));
        var report = new QualityReport("film", "full-film", Verdict.REPAIR, 70.0,
            List.of(new QualityFinding("creative_visual", "MAJOR",
                "s2@2.5｜看到：主体停住｜改成：继续推进｜保留：世界", "s2", "sheet.png")),
            List.of("s2"));
        var merged = CreativeReview.withFindingTimes(samples, shots, report, 10_000);
        assertEquals(3, merged.size());
        var added = merged.stream().filter(sample -> sample.frame() == 255).findFirst().orElseThrow();
        assertEquals("s2", added.shotId());
        // 6000ms 起算 2.5 秒 = 8500ms，对齐到 30fps 第 255 帧。
        assertEquals(8_500, added.atMs());
        // 同一份报告再应用一次不重复加帧。
        assertEquals(3, CreativeReview.withFindingTimes(merged, shots, report, 10_000).size());

        var plain = new QualityReport("film", "full-film", Verdict.REPAIR, 70.0,
            List.of(new QualityFinding("creative_visual", "MAJOR",
                "s2｜看到：主体停住｜改成：继续推进｜保留：世界", "s2", "sheet.png")),
            List.of("s2"));
        assertEquals(samples, CreativeReview.withFindingTimes(samples, shots, plain, 10_000));
    }

    @Test
    void openingFindingTimesStayInsideThePreviewWindow() {
        var late = shot("s1", 10_000, 14_000);
        var report = new QualityReport("opening", "opening", Verdict.REPAIR, 70.0,
            List.of(new QualityFinding("creative_visual", "MAJOR",
                "s1@9.0｜看到：主体停住｜改成：继续推进｜保留：世界", "s1", "opening.png")),
            List.of("s1"));
        var clamped = CreativeReview.withFindingTimes(List.of(), List.of(late), report, 12_000);
        assertEquals(1, clamped.size());
        // 12 秒预览窗口最后一帧是第 359 帧（30fps），不能被 19 秒处的意见拖出窗口。
        assertEquals(359, clamped.getFirst().frame());
        assertEquals(11_966, clamped.getFirst().atMs());
    }

    private static ShotPlan shot(String id, int start, int end) {
        return new ShotPlan(id, start, end, "测试", List.of(), List.of(), "字幕", "构图", List.of(),
            "固定", "cut", List.of(), List.of(), List.of(), "w1");
    }
}
