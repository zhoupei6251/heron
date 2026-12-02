package org.dromara.heron.service.impl.shared.production;

import org.dromara.heron.agentscope.agent.ShotDirectorAgent;
import org.dromara.heron.domain.CreativeSceneSpec;
import org.dromara.heron.domain.vo.ProductionProcessVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.enums.ProductionBizType;
import org.dromara.heron.service.impl.shared.quality.QualityReviewer;
import org.dromara.heron.service.impl.shared.support.ProductionProcessService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.dromara.heron.domain.CreativeContracts.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CreativeOpeningTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PASS = """
        {"verdict":"PASS","dimensions":{"visualEvent":85,"composition":85,"continuity":85,"pacing":85}}
        """;

    @TempDir
    Path work;

    @Test
    void oneShotRepairRetainsTheWholeOpeningAndReviewsThePublishedImplementations() throws Exception {
        var run = new ProductionRunVo(1, ProductionBizType.vibe_video, 2, 3, 1, "test", "{}");
        var first = shot("s1", 0, 6000);
        var second = shot("s2", 6000, 12_000);
        var plan = plan(first, second);
        Path composition = Files.createDirectory(work.resolve("composition"));
        Files.writeString(composition.resolve("tokens.css"), ":root{}");
        for (String asset : List.of(ProfileRegistry.FONT, ProfileRegistry.GSAP)) {
            var file = composition.resolve(asset);
            Files.createDirectories(file.getParent());
            Files.writeString(file, "fixture");
        }
        var processes = mock(ProductionProcessService.class);
        when(processes.run(eq(run), any())).thenReturn(new ProductionProcessVo(0, false, false, "", ""));
        var render = mock(NewsRenderStage.class, withSettings().useConstructor(processes, null, null));
        when(render.probeDuration(eq(run), any())).thenReturn(6.0);
        doAnswer(call -> {
            Files.writeString(work.resolve(call.<String>getArgument(4)), "video");
            return null;
        }).when(render).render(eq(run), eq(work), eq(false), anyString(), anyString());
        when(render.contactSheet(eq(run), eq(work), any(), any(), anyList(), anyInt(), anyInt(), anyInt())).thenAnswer(call ->
            Files.writeString(call.<Path>getArgument(3), "sheet"));
        var audio = mock(NewsAudioStage.class);
        when(audio.mixOpening(eq(run), eq(work), eq(12_000), isNull(), isNull(), isNull())).thenReturn(work.resolve("opening.mp4"));
        var agent = mock(ShotDirectorAgent.class);
        when(agent.enabled()).thenReturn(true);
        when(agent.direct(eq(run), any(), anyString(), any(), any())).thenAnswer(call -> {
            Files.writeString(call.<Path>getArgument(3), "<html>返工后的沙漏</html>");
            return true;
        });
        var reviewer = mock(QualityReviewer.class);
        when(reviewer.reviewCreativeFrames(eq(run), eq("shot"), anyString(), any())).thenReturn(PASS);
        when(reviewer.reviewCreativeFrames(eq(run), eq("opening"), anyString(), any())).thenReturn("""
            {"verdict":"REPAIR","dimensions":{"visualEvent":69,"composition":85,"continuity":70,"pacing":80},
            "findings":["s2 沙流偏弱"],"repairTargets":["s2"]}
            """, PASS);

        var result = new CreativeScenes(agent, reviewer, render, audio, null)
            .produce(run, work, composition, plan, null, null, null, null);

        var input = ArgumentCaptor.forClass(String.class);
        verify(reviewer, times(2)).reviewCreativeFrames(eq(run), eq("opening"), input.capture(), any());
        var initial = JSON.readTree(input.getAllValues().getFirst());
        var rechecked = JSON.readTree(input.getValue());
        assertEquals(initial.path("samples"), rechecked.path("samples"), "复审整个开场，不能漏掉未重拍镜头");
        assertEquals("s1", rechecked.path("shots").get(0).path("shotId").asString());
        assertEquals("SCENE_SPEC", rechecked.path("shots").get(0).path("implementation").asString());
        assertEquals("s2", rechecked.path("shots").get(1).path("shotId").asString());
        assertEquals("HTML", rechecked.path("shots").get(1).path("implementation").asString());
        assertEquals(result.scenes().stream().map(Artifact::id).toList(), result.reviews().getLast().parentArtifactIds());
        var goal = ArgumentCaptor.forClass(String.class);
        verify(agent).direct(eq(run), any(), goal.capture(), any(), any());
        assertTrue(goal.getValue().contains("s2 沙流偏弱"));
        assertTrue(goal.getValue().contains(CreativeSceneCompiler.compile(second).html()), "允许在上一版过审 HTML 上定点修改");
    }

    @Test
    void shotRetriesEditTheLastAttemptedHtmlInsteadOfRedrawing() throws Exception {
        var run = new ProductionRunVo(1, ProductionBizType.vibe_video, 2, 3, 1, "test", "{}");
        var only = shot("s1", 0, 6000);
        var plan = plan(only);
        Path composition = Files.createDirectory(work.resolve("composition"));
        Files.writeString(composition.resolve("tokens.css"), ":root{}");
        for (String asset : List.of(ProfileRegistry.FONT, ProfileRegistry.GSAP)) {
            var file = composition.resolve(asset);
            Files.createDirectories(file.getParent());
            Files.writeString(file, "fixture");
        }
        var processes = mock(ProductionProcessService.class);
        when(processes.run(eq(run), any())).thenReturn(new ProductionProcessVo(0, false, false, "", ""));
        var render = mock(NewsRenderStage.class, withSettings().useConstructor(processes, null, null));
        when(render.probeDuration(eq(run), any())).thenReturn(6.0);
        doAnswer(call -> {
            Files.writeString(work.resolve(call.<String>getArgument(4)), "video");
            return null;
        }).when(render).render(eq(run), eq(work), eq(false), anyString(), anyString());
        when(render.contactSheet(eq(run), eq(work), any(), any(), anyList(), anyInt(), anyInt(), anyInt())).thenAnswer(call ->
            Files.writeString(call.<Path>getArgument(3), "sheet"));
        var audio = mock(NewsAudioStage.class);
        when(audio.mixOpening(eq(run), eq(work), eq(12_000), isNull(), isNull(), isNull())).thenReturn(work.resolve("opening.mp4"));
        var agent = mock(ShotDirectorAgent.class);
        var versions = new java.util.concurrent.atomic.AtomicInteger();
        when(agent.enabled()).thenReturn(true);
        when(agent.direct(eq(run), any(), anyString(), any(), any())).thenAnswer(call -> {
            int version = versions.incrementAndGet();
            if (version == 2) {
                // 复现历史题材第 4 轮的死法：只读卡不交付，direct 按未写文件返回 false。
                return false;
            }
            Files.writeString(call.<Path>getArgument(3), "<html>第" + version + "版沙漏</html>");
            return true;
        });
        var reviewer = mock(QualityReviewer.class);
        String repair = """
            {"verdict":"REPAIR","dimensions":{"visualEvent":60,"composition":60,"continuity":60,"pacing":60},
            "findings":["沙流偏弱"],"repairTargets":["s1"]}
            """;
        when(reviewer.reviewCreativeFrames(eq(run), eq("shot"), anyString(), any())).thenReturn(repair, repair, PASS);
        when(reviewer.reviewCreativeFrames(eq(run), eq("opening"), anyString(), any())).thenReturn(PASS);

        new CreativeScenes(agent, reviewer, render, audio, null)
            .produce(run, work, composition, plan, null, null, null, null);

        var goals = ArgumentCaptor.forClass(String.class);
        verify(agent, times(3)).direct(eq(run), any(), goals.capture(), any(), any());
        var attempt2 = goals.getAllValues().get(0);
        var attempt3 = goals.getAllValues().get(1);
        var attempt4 = goals.getAllValues().get(2);
        assertTrue(attempt2.contains(CreativeSceneCompiler.compile(only).html()), "第 2 版在已渲染的编译稿上定点修改");
        assertTrue(attempt2.contains("沙流偏弱"), "审片意见与上一版一起回灌");
        assertTrue(attempt3.contains("第1版沙漏"), "第 3 版携带上一版交付的 HTML");
        assertTrue(attempt4.contains("第1版沙漏"), "未交付的上一轮不丢已审画面，仍带第 1 版");
        assertTrue(attempt4.contains("不要再读卡"), "未交付轮把迭代留给写码");
        assertFalse(attempt2.contains("不要再读卡"), "首轮返工尚未读卡，不禁止读卡");
        assertFalse(attempt3.contains("不要再读卡"), "已交付轮不限制读卡");
    }

    private static ShotPlan shot(String id, int start, int end) {
        var scene = new CreativeSceneSpec(CreativeSceneSpec.Light.SIDE,
            List.of(new CreativeSceneSpec.Entity("sand", CreativeSceneSpec.Shape.RING, 50, 40, 80, 60,
                CreativeSceneSpec.Tone.INK, CreativeSceneSpec.Material.MATTE)),
            List.of(new CreativeSceneSpec.Action(CreativeSceneSpec.Motion.GROW, "sand", 0, 1200, 60)));
        return new ShotPlan(id, start, end, "显示流失", List.of(), List.of(), "沙在流", "沙漏",
            List.of(new VisualAction(start + 600, "沙子流失", null)), "固定", "cut", List.of(), List.of(), List.of(), "w1", scene);
    }

    private static CreativeDirector.Plan plan(ShotPlan... shots) {
        var knowledge = new KnowledgeBrief("口传", "会丢什么？", "信息会流失", List.of(), List.of(), List.of());
        var visual = new VisualBible("测试", List.of(), "#142030 / #f8f0df / #efbe50", "黑体", "沙粒", "侧光", "固定",
            "流动", "居中", "同一沙漏", List.of(new World("w1", "暗室", "#142030 / #f8f0df / #efbe50", "侧光", "沙粒", "静")),
            List.of(), List.of());
        var music = new MusicMap("test", "local:test", "CC0-1.0", "preview", 120, 12_000, List.of(), List.of(), List.of());
        var duration = shots[shots.length - 1].endMs();
        var creative = new CreativeBrief("沙漏漏了什么？", "内容不变", "信息会流失", "比较", "沙漏", "刻痕",
            duration, List.of(), null);
        return new CreativeDirector.Plan(new CreativeDirector.Direction(freeze("KnowledgeBrief", knowledge, "k", List.of()),
            freeze("CreativeBrief", creative, "c", List.of())), freeze("VisualBible", visual, "v", List.of()),
            freeze("MusicMap", music, "m", List.of()),
            freeze("Storyboard", new Storyboard(VideoSpec.VERTICAL_NO_VOICE, List.of(shots)), "s", List.of()));
    }
}
