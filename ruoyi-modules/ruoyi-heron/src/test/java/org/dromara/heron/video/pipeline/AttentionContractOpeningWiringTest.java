package org.dromara.heron.video.pipeline;

import org.dromara.heron.video.director.ShotDirectorAgent;
import org.dromara.heron.video.director.ProfileRegistry;
import org.dromara.heron.video.director.AttentionContract;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.dromara.heron.domain.CreativeSceneSpec;
import org.dromara.heron.domain.CreativeContracts.HookPlan;
import org.dromara.heron.domain.CreativeContracts.HookPlan.HookScore;
import org.dromara.heron.domain.CreativeContracts.ShotPlan;
import org.dromara.heron.domain.CreativeContracts.VisualAction;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionProcessVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.kernel.observability.RunMetrics;
import org.dromara.heron.video.quality.QualityReviewer;
import org.dromara.heron.kernel.support.ProductionProcessService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 接线证明：开场评审真实路径上会调用 {@link AttentionContract}，契约拒绝进入既有返工循环，
 * 预算耗尽后失败关闭，并把拒绝码与分类写进指标。纯 Mockito，不连库、不调模型、不渲染视频。
 */
class AttentionContractOpeningWiringTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PASS = """
        {"verdict":"PASS","dimensions":{"visualEvent":85,"composition":85,"continuity":85,"pacing":85}}
        """;

    @TempDir
    Path work;

    private final CreativeDirector director = mock(CreativeDirector.class);

    @Test
    void openingPathInvokesContractAndRejectsWhenPromiseUndelivered() throws Exception {
        var run = new ProductionRunVo(1, ProductionBizType.vibe_video, 2, 3, 1, "test", "{}");
        var shot = shot();
        var plan = planWithMismatchedHook(shot);
        Path composition = Files.createDirectory(work.resolve("composition"));
        Files.writeString(composition.resolve("tokens.css"), ":root{}");
        for (String asset : List.of(ProfileRegistry.FONT, ProfileRegistry.GSAP)) {
            var file = composition.resolve(asset);
            Files.createDirectories(file.getParent());
            Files.writeString(file, "fixture");
        }
        var processes = mock(ProductionProcessService.class);
        when(processes.run(eq(run), any())).thenReturn(new ProductionProcessVo(0, false, false, "", ""));
        var render = mock(VideoRenderStage.class, withSettings().useConstructor(processes, null, null));
        when(render.checkComposition(eq(run), any(), anyString())).thenReturn(JSON.readTree("{\"ok\":true}"));
        when(render.probeDuration(eq(run), any())).thenReturn(6.0);
        doAnswer(call -> {
            Files.writeString(work.resolve(call.<String>getArgument(4)), "video");
            return null;
        }).when(render).render(eq(run), eq(work), eq(false), anyString(), anyString());
        when(render.contactSheet(eq(run), eq(work), any(), any(), anyList(), anyInt(), anyInt(), anyInt())).thenAnswer(call ->
            Files.writeString(call.<Path>getArgument(3), "sheet"));
        var audio = mock(VideoAudioStage.class);
        when(audio.mixOpening(eq(run), eq(work), eq(12_000), isNull(), isNull(), isNull())).thenReturn(work.resolve("opening.mp4"));
        var agent = mock(ShotDirectorAgent.class);
        when(agent.enabled()).thenReturn(true);
        when(agent.direct(eq(run), any(), anyString(), any(), any())).thenAnswer(call -> {
            Files.writeString(call.<Path>getArgument(3), "<html>返工后的沙堆</html>");
            return true;
        });
        var reviewer = mock(QualityReviewer.class);
        when(reviewer.arbitrateWithJev(any(), anyString(), anyString(), anyString())).thenReturn(Boolean.TRUE);
        when(reviewer.reviewCreativeFrames(eq(run), eq("shot"), anyString(), any())).thenReturn(PASS);
        when(reviewer.reviewCreativeFrames(eq(run), eq("opening"), anyString(), any())).thenReturn(PASS);
        when(reviewer.reflect(eq(run), eq("opening"), any(), any())).thenReturn(new QualityReviewer.Reflection(
            List.of("s1"), Map.of("s1", List.of("visualEvent")), "根因", "修法方向", List.of("scene")));

        var registry = new SimpleMeterRegistry();
        var metrics = RunMetrics.forRegistry(registry);

        var e = assertThrows(HeronBusinessException.class, () ->
            new CreativeScenes(agent, reviewer, render, audio, null, false, null, metrics)
                .produce(run, work, composition, plan, director, null, null, null, null));

        assertTrue(e.getCode().startsWith("attention_"), "应抛出契约错误码，实际 " + e.getCode());
        assertEquals(AttentionContract.CODE_PROMISE_SUBJECT_MISSING, e.getCode());
        // 契约拒绝已落指标：错误码与分类都可归因；首轮与返工复检都会计数，故至少一次。
        double rejected = registry.get("heron.vibe.attention_contract.rejected")
            .tag("code", AttentionContract.CODE_PROMISE_SUBJECT_MISSING)
            .tag("category", "NARRATIVE").counter().count();
        assertTrue(rejected >= 1.0, "契约拒绝必须写入指标，实际 " + rejected);
    }

    private static ShotPlan shot() {
        var scene = new CreativeSceneSpec(CreativeSceneSpec.Light.SIDE, List.of(), List.of());
        return new ShotPlan("s1", 0, 6000, "沙堆在桌面上流失", List.of(), List.of(), "沙堆在桌面上流失",
            "沙堆居中", List.of(new VisualAction(600, "沙子流失", null)), "固定", "cut",
            List.of(), List.of(), List.of(), "w1", scene);
    }

    private static CreativeDirector.Plan planWithMismatchedHook(ShotPlan... shots) {
        var knowledge = new org.dromara.heron.domain.CreativeContracts.KnowledgeBrief("口传", "会丢什么？", "信息会流失",
            List.of(), List.of(), List.of());
        var visual = new org.dromara.heron.domain.CreativeContracts.VisualBible("测试", List.of(),
            "#142030 / #f8f0df / #efbe50", "黑体", "沙粒", "侧光", "固定", "流动", "居中", "同一沙漏",
            List.of(new org.dromara.heron.domain.CreativeContracts.World("w1", "暗室", "#142030 / #f8f0df / #efbe50",
                "侧光", "沙粒", "静")), List.of(), List.of());
        var music = new org.dromara.heron.domain.CreativeContracts.MusicMap("test", "local:test", "CC0-1.0", "preview",
            120, 12_000, List.of(), List.of(), List.of());
        var duration = shots[shots.length - 1].endMs();
        var hook = new HookPlan("visual_spectacle", "蛋糕被刀切开", "蛋糕去了哪里", "这块蛋糕去了哪里",
            new HookScore(5, 5, 5, 5, 5));
        var creative = new org.dromara.heron.domain.CreativeContracts.CreativeBrief("蛋糕去了哪里？", "内容不变",
            "信息会流失", "比较", "蛋糕", "刻痕", duration, List.of(), null, null, null, hook);
        var storyboard = new org.dromara.heron.domain.CreativeContracts.Storyboard(
            org.dromara.heron.domain.CreativeContracts.VideoSpec.VERTICAL_NO_VOICE, List.of(shots));
        var direction = new CreativeDirector.Direction(
            org.dromara.heron.domain.CreativeContracts.freeze("KnowledgeBrief", knowledge, "k", List.of()),
            org.dromara.heron.domain.CreativeContracts.freeze("CreativeBrief", creative, "c", List.of()));
        return new CreativeDirector.Plan(
            direction,
            org.dromara.heron.domain.CreativeContracts.freeze("VisualBible", visual, "v", List.of()),
            org.dromara.heron.domain.CreativeContracts.freeze("MusicMap", music, "m", List.of()),
            org.dromara.heron.domain.CreativeContracts.freeze("Storyboard", storyboard, "s", List.of()));
    }
}
