package org.dromara.heron.video.pipeline;

import org.dromara.common.core.utils.SpringUtils;
import org.dromara.heron.api.contract.ProductionGate;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.creative.CreativeBrief;
import org.dromara.heron.domain.creative.CreativeContracts;
import org.dromara.heron.domain.creative.HookPlan;
import org.dromara.heron.domain.creative.HookScore;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionProcessVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import org.dromara.heron.kernel.support.ProductionProcessService;
import org.dromara.heron.video.quality.VideoSignalCheck;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.support.GenericApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VideoDeliveryChecksRegressionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir Path work;

    @BeforeAll
    static void initializeJsonContext() {
        var context = new GenericApplicationContext();
        context.registerBean(JsonMapper.class, () -> JSON);
        context.refresh();
        new SpringUtils().setApplicationContext(context);
    }

    @Test
    void stagedReviewRetainsShotEvidenceAcrossFinalization() {
        var signal = signalGate("freeze_start: 1.5\nfreeze_end: 4.5");
        var mode = new ProductionGate("narration_mode", "CreativeBrief#narrationReason", "模型按题材选择",
            Map.of("requested", "auto", "resolved", "voiceover", "reason", "因果关系需要讲解"));
        var cover = new ProductionGate("cover", "final.mp4#first-frame", "封面尺寸正确",
            Map.of("variants", 3, "selected", "v2", "headline", "冰面下的气泡"));
        var state = new VibeStageOrchestrator.State();
        state.gates = JSON.valueToTree(List.of(signal, mode, cover));
        String checks = ProductionGates.gateJson(VibeStageSnapshot.gates(state));
        VideoProductionChecks.validateChecks(checks, Set.of("video_signal", "narration_mode", "cover"));
        var span = JSON.readTree(checks).get(0).path("measured").path("freezeSpans").get(0);
        assertEquals(1.5, span.path("startSec").asDouble());
        assertEquals(4.5, span.path("endSec").asDouble());
        assertEquals(JSON.readTree("[\"s1\",\"s2\"]"), span.path("shotIds"));
    }

    @Test
    void usesFrozenHookForCoverBeforeCreativeReportExists() {
        var hook = new HookPlan("counterintuitive", "冰面下有3层气泡", "为什么分层", "气泡冻成了几层",
            new HookScore(5, 5, 5, 5, 5));
        var brief = new CreativeBrief("冰里有什么", "误解", "结论", "比较", "气泡", "分层", 30000,
            List.of(), null, null, null, hook);
        var direction = new CreativeDirector.Direction(null, CreativeContracts.freeze("CreativeBrief", brief, "c", List.of()));
        var plan = new CreativeDirector.Plan(direction, null, null, null);
        var card = VideoDeliveryOrchestrator.coverBrief(plan);
        assertEquals(hook.hookText(), card.headline());
        assertEquals("3层", card.contrast());
        assertEquals(1, card.selected());
    }

    @Test
    void cleanSignalAndMusicOnlyRemainDeliverable() {
        var signal = signalGate("");
        assertEquals(List.of(), signal.measured().get("freezeSpans"));
        var mode = new ProductionGate("narration_mode", "CreativeBrief#narrationReason", "制作单指定",
            Map.of("requested", "music", "resolved", "music", "reason", ""));
        VideoProductionChecks.validateChecks(ProductionGates.gateJson(List.of(signal, mode)),
            Set.of("video_signal", "narration_mode"));
        var legacy = new ProductionGate("video_signal", "final.mp4:vf", "旧版冻结计数", Map.of("freezeSpans", 0));
        VideoProductionChecks.validateChecks(ProductionGates.gateJson(List.of(legacy)), Set.of("video_signal"));
    }

    @Test
    void rejectsMalformedAndMisplacedDiagnostics() {
        rejects("video_signal", "freezeSpans", List.of(Map.of("startSec", 3, "endSec", 1, "shotIds", List.of())));
        rejects("video_signal", "freezeSpans", List.of(Map.of("startSec", 1, "endSec", 3, "shotIds", List.of("../s1"))));
        rejects("video_signal", "freezeSpans", List.of(Map.of("startSec", 1, "endSec", 3, "shotIds", List.of(), "path", "x")));
        rejects("video_signal", "freezeSpans", List.of(Map.of("startSec", "1", "endSec", 3, "shotIds", List.of())));
        rejects("narration_mode", "requested", "unknown");
        rejects("narration_mode", "resolved", "auto");
        rejects("narration_mode", "reason", "../record");
        rejects("cover", "selected", "v4");
        rejects("cover", "headline", "a".repeat(13));
        rejects("trend", "headline", "文案");
        rejects("trend", "freezeSpans", List.of());
        rejects("cover", "path", "hidden");
    }

    @Test
    void blackFramesAndMissingEvidenceStillBlockDelivery() {
        var black = assertThrows(HeronBusinessException.class, () -> signalGate("black_start:1 black_end:4"));
        assertEquals("news_video_black_frame", black.getCode());
        String checks = ProductionGates.gateJson(List.of(signalGate("")));
        var missing = assertThrows(HeronBusinessException.class,
            () -> VideoProductionChecks.validateChecks(checks, Set.of("video_signal", "evidence")));
        assertEquals("news_checks_incomplete", missing.getCode());
    }

    private ProductionGate signalGate(String ffmpegLog) {
        var run = new ProductionRunVo(1, ProductionBizType.vibe_video, 2, 3, 1, "test", "{}", true);
        var processes = mock(ProductionProcessService.class);
        var artifacts = mock(ProductionArtifactService.class);
        when(artifacts.prepareWorkDirectory(run)).thenReturn(work);
        when(processes.run(eq(run), any())).thenReturn(
            new ProductionProcessVo(0, false, false, "duration=6.0", ""),
            new ProductionProcessVo(0, false, false, "", ffmpegLog));
        return new VideoRenderStage(processes, null, artifacts).videoSignalGate(run, work, work.resolve("final.mp4"),
            List.of(new VideoSignalCheck.ShotWindow("s1", 0, 3000), new VideoSignalCheck.ShotWindow("s2", 3000, 6000)));
    }

    private static void rejects(String gate, String key, Object value) {
        String checks = ProductionGates.gateJson(List.of(new ProductionGate(gate, "report", "实测", Map.of(key, value))));
        var failure = assertThrows(HeronBusinessException.class, () -> VideoProductionChecks.validateChecks(checks, Set.of(gate)));
        assertEquals("news_checks_invalid", failure.getCode());
    }
}
