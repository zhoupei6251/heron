package org.dromara.heron.video.pipeline;

import org.dromara.common.core.utils.SpringUtils;
import org.dromara.heron.api.contract.ProductionGate;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.creative.*;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionProcessVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import org.dromara.heron.kernel.support.ProductionProcessService;
import org.dromara.heron.video.quality.QualityReviewer;
import org.dromara.heron.video.quality.VideoMotionProfile;
import org.dromara.heron.video.quality.VideoSignalCheck;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.context.support.GenericApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.dromara.heron.domain.creative.CreativeContracts.freeze;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 视频审片证据：运动曲线口径、闸 measured 校验与运动曲线进入整片审片输入。 */
class VideoReviewEvidenceRegressionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir Path work;

    @BeforeAll
    static void initializeJsonContext() {
        var context = new GenericApplicationContext();
        context.registerBean(JsonMapper.class, () -> JSON);
        context.refresh();
        new SpringUtils().setApplicationContext(context);
    }

    /** 前 split 帧近乎静止（0.01），之后每秒都在动（1.0）；首帧 YDIF 不计入每秒均值。 */
    private static String ydifLog(int frames, int split) {
        StringBuilder log = new StringBuilder();
        for (int i = 0; i < frames; i++) {
            log.append("frame:").append(i).append("    pts:").append(i).append("    pts_time:").append(i / 30.0).append('\n');
            log.append("lavfi.signalstats.YDIF=").append(i == 0 ? "0" : i < split ? "0.0100" : "1.0000").append('\n');
        }
        return log.toString();
    }

    @Test
    void motionProfileMatchesTheMeasureCurveAndPeaks() {
        VideoMotionProfile.Result result = VideoMotionProfile.parse(ydifLog(60, 30), 2.0);
        assertEquals(2.0, result.seconds(), 0.001);
        assertEquals(2, result.motionCurve().size());
        assertEquals(0.01, result.motionCurve().get(0), 0.0001);
        assertEquals(1.0, result.motionCurve().get(1), 0.0001);
        assertEquals(1, result.flatSeconds());
        assertEquals(List.of(new VideoMotionProfile.Peak(1, 1.0)), result.motionPeaks());
        var map = result.toMap();
        assertEquals(1, map.get("flatSeconds"));
        assertEquals(List.of(Map.of("sec", 1, "diff", 1.0)), map.get("motionPeaks"));
    }

    @Test
    void emptyOutputYieldsAFlatCurveInsteadOfFailing() {
        VideoMotionProfile.Result result = VideoMotionProfile.parse("", 3.0);
        assertEquals(List.of(0.0, 0.0, 0.0), result.motionCurve());
        assertEquals(3, result.flatSeconds());
        assertTrue(result.motionPeaks().isEmpty());
    }

    @Test
    void motionMeasurementsAreAcceptedAndMalformedShapesRejected() {
        var good = new ProductionGate("video_signal", "final.mp4:vf", "无黑场；运动曲线平秒 1 秒",
            Map.of("freezeSpans", 0, "motionCurve", List.of(0.01, 1.0),
                "motionPeaks", List.of(Map.of("sec", 1, "diff", 1.0)), "motionFlatSeconds", 1));
        assertDoesNotThrow(() -> VideoProductionChecks.validateChecks(
            ProductionGates.gateJson(List.of(good)), Set.of("video_signal")));

        rejects("video_signal", "motionCurve", List.of());
        rejects("video_signal", "motionCurve", List.of(-0.1));
        rejects("video_signal", "motionCurve", List.of("0.5"));
        rejects("video_signal", "motionCurve", List.of(256.0));
        rejects("video_signal", "motionPeaks", List.of(Map.of("sec", 1, "diff", 1.0, "extra", 1)));
        rejects("video_signal", "motionPeaks", List.of(Map.of("sec", "1", "diff", 1.0)));
        rejects("video_signal", "motionPeaks", List.of(Map.of("sec", -1, "diff", 1.0)));
        rejects("video_signal", "motionPeaks", List.of(Map.of("sec", 0, "diff", -1.0)));
        rejects("video_signal", "motionPeaks", List.of(Map.of("sec", 0, "diff", 1.0),
            Map.of("sec", 1, "diff", 1.0), Map.of("sec", 2, "diff", 1.0), Map.of("sec", 3, "diff", 1.0)));
        rejects("video_signal", "motionFlatSeconds", -1);
        rejects("video_signal", "motionFlatSeconds", 1.5);
    }

    @Test
    void signalGateCarriesTheMotionProfileIntoMeasured() {
        var run = new ProductionRunVo(1, ProductionBizType.vibe_video, 2, 3, 1, "test", "{}", true);
        var processes = mock(ProductionProcessService.class);
        var artifacts = mock(ProductionArtifactService.class);
        when(artifacts.prepareWorkDirectory(run)).thenReturn(work);
        when(processes.run(eq(run), any())).thenReturn(
            new ProductionProcessVo(0, false, false, "duration=2.0", ""),
            new ProductionProcessVo(0, false, false, ydifLog(60, 30), ""),
            new ProductionProcessVo(0, false, false, "duration=2.0", ""),
            new ProductionProcessVo(0, false, false, "", ""));
        var render = new VideoRenderStage(processes, null, artifacts);
        var motion = render.motionProfile(run, work, work.resolve("final.mp4"));
        var gate = render.videoSignalGate(run, work, work.resolve("final.mp4"),
            List.of(new VideoSignalCheck.ShotWindow("s1", 0, 2000)), motion);
        assertEquals(1, gate.measured().get("motionFlatSeconds"));
        assertTrue(gate.measured().get("motionCurve") instanceof List<?>);
        var curve = (List<?>) gate.measured().get("motionCurve");
        assertEquals(2, curve.size());
        assertEquals(0.01, ((Number) curve.get(0)).doubleValue(), 0.0001);
        assertEquals(1.0, ((Number) curve.get(1)).doubleValue(), 0.0001);
        assertTrue(gate.reason().contains("平秒 1 秒"));
        assertDoesNotThrow(() -> VideoProductionChecks.validateChecks(
            ProductionGates.gateJson(List.of(gate)), Set.of("video_signal")));
    }

    @Test
    void fullFilmReviewInputCarriesTheMotionProfile() {
        var shot = new ShotPlan("s1", 0, 4_000, "测试", List.of(), List.of(), "字幕", "构图", List.of(),
            "固定", "cut", List.of(), List.of(), List.of(), "w1");
        var reviewer = mock(QualityReviewer.class);
        when(reviewer.arbitrateWithJev(any(), anyString(), anyString(), anyString())).thenReturn(Boolean.TRUE);
        when(reviewer.reviewCreativeFrames(any(), eq("full-film"), anyString(), any())).thenReturn("""
            {"verdict":"PASS","dimensions":{"visualEvent":88,"composition":86,"continuity":84,"pacing":85},
            "hard":[],"findings":[],"repairTargets":[]}
            """);
        var review = new CreativeSceneReview(reviewer, null);
        var samples = List.of(new DirectorVisualRework.Sample(30, 1_000, "s1"));
        var motion = JSON.valueToTree(new VideoMotionProfile.Result(4.0, List.of(0.2, 0.8, 0.1, 0.3),
            List.of(new VideoMotionProfile.Peak(1, 0.8)), 0).toMap());
        review.review(null, "full-film", "film", plan(shot), List.of(shot), Path.of("sheet.png"), samples,
            Map.of(), motion);
        var input = ArgumentCaptor.forClass(String.class);
        verify(reviewer).reviewCreativeFrames(any(), eq("full-film"), input.capture(), any());
        var tree = JSON.readTree(input.getValue());
        assertEquals(4, tree.path("motionProfile").path("motionCurve").size());
        assertEquals(0.8, tree.path("motionProfile").path("motionPeaks").get(0).path("diff").asDouble(), 0.001);
    }

    @Test
    void reviewInputOmitsMotionProfileWhenAbsent() {
        var shot = new ShotPlan("s1", 0, 4_000, "测试", List.of(), List.of(), "字幕", "构图", List.of(),
            "固定", "cut", List.of(), List.of(), List.of(), "w1");
        var reviewer = mock(QualityReviewer.class);
        when(reviewer.arbitrateWithJev(any(), anyString(), anyString(), anyString())).thenReturn(Boolean.TRUE);
        when(reviewer.reviewCreativeFrames(any(), eq("full-film"), anyString(), any())).thenReturn("""
            {"verdict":"PASS","dimensions":{"visualEvent":88,"composition":86,"continuity":84,"pacing":85},
            "hard":[],"findings":[],"repairTargets":[]}
            """);
        var review = new CreativeSceneReview(reviewer, null);
        review.review(null, "full-film", "film", plan(shot), List.of(shot), Path.of("sheet.png"),
            List.of(new DirectorVisualRework.Sample(30, 1_000, "s1")), Map.of());
        var input = ArgumentCaptor.forClass(String.class);
        verify(reviewer).reviewCreativeFrames(any(), eq("full-film"), input.capture(), any());
        var tree = JSON.readTree(input.getValue());
        assertTrue(tree.path("motionProfile").isMissingNode());
    }

    private static CreativeDirector.Plan plan(ShotPlan shot) {
        var knowledge = new KnowledgeBrief("口传", "会丢什么？", "信息会流失", List.of(), List.of(), List.of());
        var visual = new VisualBible("测试", List.of(), "#142030 / #f8f0df / #efbe50", "黑体", "沙粒", "侧光", "固定",
            "流动", "居中", "同一沙漏", List.of(new World("w1", "暗室", "#142030 / #f8f0df / #efbe50", "侧光", "沙粒", "静")),
            List.of(), List.of());
        var music = new MusicMap("test", "local:test", "CC0-1.0", "preview", 120, 4_000, List.of(), List.of(), List.of());
        var creative = new CreativeBrief("沙漏漏了什么？", "内容不变", "信息会流失", "比较", "沙漏", "刻痕",
            4_000, List.of(), null);
        return new CreativeDirector.Plan(
            new CreativeDirector.Direction(freeze("KnowledgeBrief", knowledge, "k", List.of()),
                freeze("CreativeBrief", creative, "c", List.of())),
            freeze("VisualBible", visual, "v", List.of()),
            freeze("MusicMap", music, "m", List.of()),
            freeze("Storyboard", new Storyboard(VideoSpec.VERTICAL_NO_VOICE, List.of(shot)), "s", List.of()));
    }

    private static void rejects(String gate, String key, Object value) {
        String checks = ProductionGates.gateJson(List.of(new ProductionGate(gate, "report", "实测", Map.of(key, value))));
        var failure = assertThrows(HeronBusinessException.class,
            () -> VideoProductionChecks.validateChecks(checks, Set.of(gate)));
        assertEquals("news_checks_invalid", failure.getCode());
    }
}
