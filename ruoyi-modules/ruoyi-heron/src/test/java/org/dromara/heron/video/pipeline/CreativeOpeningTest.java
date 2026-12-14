package org.dromara.heron.video.pipeline;

import org.dromara.heron.video.director.ProfileRegistry;
import org.dromara.heron.video.director.ShotDirectorAgent;
import org.dromara.heron.domain.creative.*;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionProcessVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.video.quality.QualityReviewer;
import org.dromara.heron.kernel.support.ProductionProcessService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.dromara.heron.domain.creative.CreativeContracts.*;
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

    /** 这些用例验手写 HTML 的返工路径：声明式返工交给 director，mock 返回 null 即回落 HTML。 */
    private final CreativeDirector director = mock(CreativeDirector.class);

    @Test
    void fusesWhenTheSameShotIsNamedWithTheSameSeenFactTwiceInARow() {
        // 熔断只看「看到」段：同一镜连续两轮看到同一事实 = 重拍没有改变画面，再拍只是烧预算。
        var previous = report("s1｜看到：纯净文字卡片叠出｜改成：把问题贴到纸页上｜保留：纸页世界");
        var same = report("s1｜看到：纯净文字卡片叠出｜改成：让纸页同时移动｜保留：纸页世界");
        var changed = report("s1｜看到：纸页移动过慢｜改成：加快纸页入场｜保留：纸页世界");
        assertTrue(CreativeScenes.sameOpeningComplaint(previous, same), "同镜同事实必须熔断");
        assertFalse(CreativeScenes.sameOpeningComplaint(previous, changed), "看到的事实变了就继续返工");
        assertFalse(CreativeScenes.sameOpeningComplaint(null, same), "第一轮没有上一轮可比较");
    }

    private static QualityReport report(String finding) {
        return new QualityReport("s1", "opening", Verdict.REPAIR, null,
            List.of(new QualityFinding("failed_quality", "MAJOR", finding, "s1", "opening.png")),
            List.of("s1"), List.of(), Map.of());
    }

    @Test
    void oneShotRepairRetainsTheWholeOpeningAndReviewsThePublishedImplementations() throws Exception {
        var run = new ProductionRunVo(1, ProductionBizType.vibe_video, 2, 3, 1, "test", "{}");
        var first = shot("s1", 0, 6000);
        var second = shot("s2", 6000, 12_794, new VisualAction(12_793, "另一侧沙漏翻转", null));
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
        var render = mock(VideoRenderStage.class, withSettings().useConstructor(processes, null, null));
        when(render.checkComposition(eq(run), eq(work), anyString())).thenReturn(JSON.readTree("{\"ok\":true}"));
        when(render.probeDuration(eq(run), any())).thenReturn(6.0, 6.8);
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
            Files.writeString(call.<Path>getArgument(3), "<html>返工后的沙漏</html>");
            return true;
        });
        var reviewer = mock(QualityReviewer.class);
        when(reviewer.arbitrateWithJev(any(), anyString(), anyString(), anyString())).thenReturn(Boolean.TRUE);
        when(reviewer.reviewCreativeFrames(eq(run), eq("shot"), anyString(), any())).thenReturn(PASS);
        when(reviewer.reviewCreativeFrames(eq(run), eq("opening"), anyString(), any())).thenReturn("""
            {"verdict":"REPAIR","dimensions":{"visualEvent":69,"composition":85,"continuity":70,"pacing":80},
            "findings":["s1｜看到：前镜世界偏暖｜改成：核对底色｜保留：暖光",
                "s2｜看到：沙流偏弱｜改成：加强沙流的可见推进｜保留：世界与母题"],"repairTargets":["s2"]}
            """, PASS);
        when(reviewer.reflect(eq(run), eq("opening"), any(), any())).thenReturn(new QualityReviewer.Reflection(
            List.of("s2"), Map.of("s2", List.of("visualEvent")), "沙流几乎没有位移", "把 GROW 幅度提到 30% 以上",
            List.of("scene", "actions", "composition")));

        var result = new CreativeScenes(agent, reviewer, render, audio, null)
            .produce(run, work, composition, plan, director, null, null, null, null);

        var input = ArgumentCaptor.forClass(String.class);
        verify(reviewer, times(2)).reviewCreativeFrames(eq(run), eq("opening"), input.capture(), any());
        var initial = JSON.readTree(input.getAllValues().getFirst());
        var rechecked = JSON.readTree(input.getValue());
        assertEquals(initial.path("samples"), rechecked.path("samples"), "复审整个开场，不能漏掉未重拍镜头");
        assertEquals("s1", rechecked.path("shots").get(0).path("shotId").asString());
        assertEquals("SCENE_SPEC", rechecked.path("shots").get(0).path("implementation").asString());
        var openingShot = rechecked.path("shots").get(1);
        assertEquals("s2", openingShot.path("shotId").asString());
        assertEquals("HTML", openingShot.path("implementation").asString());
        assertEquals(12_000, openingShot.path("endMs").asInt());
        assertEquals("cut", openingShot.path("transitionOut").asString());
        assertEquals("同一沙漏", rechecked.path("continuityRules").asString());
        assertEquals(1, openingShot.path("actions").size(), "开场评委只能看到窗口内的动作");
        var openingFrames = rechecked.path("samples");
        assertTrue(openingFrames.valueStream().allMatch(frame -> frame.path("atMs").asInt() < 12_000));
        assertTrue(openingFrames.valueStream().anyMatch(frame -> "s2".equals(frame.path("shotId").asString())
            && Math.abs(frame.path("atMs").asInt() - 6800) <= 34), "沙流动作进行中应有取样");
        assertTrue(openingFrames.valueStream().anyMatch(frame -> "s2".equals(frame.path("shotId").asString())
            && Math.abs(frame.path("atMs").asInt() - 7000) <= 34), "沙流动作后应有取样");
        assertEquals(result.scenes().stream().map(Artifact::id).toList(), result.reviews().getLast().parentArtifactIds());
        var goal = ArgumentCaptor.forClass(String.class);
        verify(agent).direct(eq(run), any(), goal.capture(), any(), any());
        assertTrue(goal.getValue().contains("s2｜看到：沙流偏弱"), "开场意见回灌到返工任务卡");
        assertFalse(goal.getValue().contains("前镜世界偏暖"), "仅将返工目标自身的意见送给该镜导演");
        assertTrue(goal.getValue().contains("返修诊断"), "reflect 诊断随意见一起进返工任务卡");
        assertTrue(goal.getValue().contains("沙流几乎没有位移"), "诊断的根因可见");
        assertTrue(goal.getValue().contains("把 GROW 幅度提到 30% 以上"), "诊断的修法方向可见");
        assertTrue(goal.getValue().contains(CreativeSceneCompiler.compile(second).html()), "允许在上一版过审 HTML 上定点修改");
    }

    @Test
    void openingReworkCarriesFindingsFromAllPreviousRounds() throws Exception {
        // 重跑 11：四轮意见各自只带当轮，导演满足第 N 轮就丢第 N-1 轮，主体在「细线」与「剖面」间摇摆。
        // 历轮意见必须累积进任务卡，让返工同时满足所有未消除的要求。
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
        var render = mock(VideoRenderStage.class, withSettings().useConstructor(processes, null, null));
        when(render.checkComposition(eq(run), eq(work), anyString())).thenReturn(JSON.readTree("{\"ok\":true}"));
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
            Files.writeString(call.<Path>getArgument(3), "<html>返工后的沙漏</html>");
            return true;
        });
        var reviewer = mock(QualityReviewer.class);
        when(reviewer.arbitrateWithJev(any(), anyString(), anyString(), anyString())).thenReturn(Boolean.TRUE);
        when(reviewer.reviewCreativeFrames(eq(run), eq("shot"), anyString(), any())).thenReturn(PASS);
        String round1 = """
            {"verdict":"REPAIR","dimensions":{"visualEvent":69,"composition":85,"continuity":70,"pacing":80},
            "findings":["s2｜看到：第一轮意见甲｜改成：修法甲｜保留：世界"],"repairTargets":["s2"]}
            """;
        String round2 = """
            {"verdict":"REPAIR","dimensions":{"visualEvent":70,"composition":85,"continuity":71,"pacing":81},
            "findings":["s2｜看到：第二轮意见乙｜改成：修法乙｜保留：世界"],"repairTargets":["s2"]}
            """;
        when(reviewer.reviewCreativeFrames(eq(run), eq("opening"), anyString(), any())).thenReturn(round1, round2, PASS);
        when(reviewer.reflect(eq(run), eq("opening"), any(), any())).thenReturn(new QualityReviewer.Reflection(
            List.of("s2"), Map.of("s2", List.of("visualEvent")), "根因", "修法方向", List.of("scene")));

        new CreativeScenes(agent, reviewer, render, audio, null)
            .produce(run, work, composition, plan, director, null, null, null, null);

        var goals = ArgumentCaptor.forClass(String.class);
        verify(agent, times(2)).direct(eq(run), any(), goals.capture(), any(), any());
        var firstRework = goals.getAllValues().get(0);
        var secondRework = goals.getAllValues().get(1);
        assertTrue(firstRework.contains("第一轮意见甲"), "首轮只带当轮意见");
        assertFalse(firstRework.contains("历轮意见"), "首轮没有历史可带");
        assertTrue(secondRework.contains("第二轮意见乙"), "次轮带当轮意见");
        assertTrue(secondRework.contains("第一轮意见甲"), "次轮必须同时带上一轮意见，防打地鼠");
    }

    @Test
    void reflectFailureFallsBackToFindingsWithoutInterruptingRework() throws Exception {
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
        var render = mock(VideoRenderStage.class, withSettings().useConstructor(processes, null, null));
        when(render.checkComposition(eq(run), eq(work), anyString())).thenReturn(JSON.readTree("{\"ok\":true}"));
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
            Files.writeString(call.<Path>getArgument(3), "<html>返工后的沙漏</html>");
            return true;
        });
        var reviewer = mock(QualityReviewer.class);
        when(reviewer.arbitrateWithJev(any(), anyString(), anyString(), anyString())).thenReturn(Boolean.TRUE);
        when(reviewer.reviewCreativeFrames(eq(run), eq("shot"), anyString(), any())).thenReturn(PASS);
        when(reviewer.reviewCreativeFrames(eq(run), eq("opening"), anyString(), any())).thenReturn("""
            {"verdict":"REPAIR","dimensions":{"visualEvent":69,"composition":85,"continuity":70,"pacing":80},
            "findings":["s2｜看到：沙流偏弱｜改成：加强沙流的可见推进｜保留：世界与母题"],"repairTargets":["s2"]}
            """, PASS);
        // 诊断侧故障：reflect 抛错不得中断返工，也不消耗返工预算
        when(reviewer.reflect(eq(run), eq("opening"), any(), any()))
            .thenThrow(new org.dromara.heron.domain.HeronBusinessException(503, "quality_reflect_unavailable", "模型不可用"));

        var result = new CreativeScenes(agent, reviewer, render, audio, null)
            .produce(run, work, composition, plan, director, null, null, null, null);

        var goal = ArgumentCaptor.forClass(String.class);
        verify(agent).direct(eq(run), any(), goal.capture(), any(), any());
        assertTrue(goal.getValue().contains("s2｜看到：沙流偏弱"), "诊断失败时审片意见仍回灌");
        assertFalse(goal.getValue().contains("返修诊断"), "诊断失败不把空诊断写进任务卡");
        verify(reviewer, times(1)).reflect(eq(run), eq("opening"), any(), any());
        verify(agent, times(1)).direct(eq(run), any(), anyString(), any(), any());
        assertEquals(result.reviews().getLast().body().verdict(), Verdict.PASS, "第二轮复审通过，返工闭环不受诊断故障影响");
    }

    @Test
    void shotRetriesEditTheLastAttemptedSceneInsteadOfRedrawing() throws Exception {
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
        var render = mock(VideoRenderStage.class, withSettings().useConstructor(processes, null, null));
        when(render.checkComposition(eq(run), eq(work), anyString())).thenReturn(JSON.readTree("{\"ok\":true}"));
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
        when(reviewer.arbitrateWithJev(any(), anyString(), anyString(), anyString())).thenReturn(Boolean.TRUE);
        String repair = """
            {"verdict":"REPAIR","dimensions":{"visualEvent":60,"composition":60,"continuity":60,"pacing":60},
            "findings":["s1｜看到：沙流偏弱｜改成：推进沙流｜保留：世界与母题"],"repairTargets":["s1"]}
            """;
        when(reviewer.reviewCreativeFrames(eq(run), eq("shot"), anyString(), any())).thenReturn(repair, repair, PASS);
        when(reviewer.reviewCreativeFrames(eq(run), eq("opening"), anyString(), any())).thenReturn(PASS);

        new CreativeScenes(agent, reviewer, render, audio, null)
            .produce(run, work, composition, plan, director, null, null, null, null);

        var goals = ArgumentCaptor.forClass(String.class);
        verify(agent, times(3)).direct(eq(run), any(), goals.capture(), any(), any());
        var attempt2 = goals.getAllValues().get(0);
        var attempt3 = goals.getAllValues().get(1);
        var attempt4 = goals.getAllValues().get(2);
        assertTrue(attempt2.contains(CreativeSceneCompiler.compile(only).provenance().scene()),
            "第 2 版带上上一版的场景声明，而不是重画");
        assertFalse(attempt2.contains("<!doctype html>"), "声明式返工不再回灌编译产物：要改的是源，不是生成物");
        assertTrue(attempt2.contains("沙流偏弱"), "审片意见与上一版一起回灌");
        assertTrue(attempt3.contains("第1版沙漏"), "第 3 版携带上一版交付的 HTML");
        assertTrue(attempt4.contains("第1版沙漏"), "未交付的上一轮不丢已审画面，仍带第 1 版");
        assertTrue(attempt4.contains("不要再读卡"), "未交付轮把迭代留给写码");
        assertFalse(attempt2.contains("不要再读卡"), "首轮返工尚未读卡，不禁止读卡");
        assertFalse(attempt3.contains("不要再读卡"), "已交付轮不限制读卡");
    }

    @Test
    void openingLayoutGateRejectsCheckErrorsBeforeMixing() throws Exception {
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
        var render = mock(VideoRenderStage.class, withSettings().useConstructor(processes, null, null));
        when(render.checkComposition(eq(run), eq(work), eq("composition"))).thenReturn(JSON.readTree(
            "{\"ok\":false,\"lint\":{\"errorCount\":2},\"layout\":{\"errorCount\":0}}"));
        when(render.checkComposition(eq(run), eq(work), eq("creative-staging/s1")))
            .thenReturn(JSON.readTree("{\"ok\":true}"));
        when(render.probeDuration(eq(run), any())).thenReturn(6.0);
        when(render.contactSheet(eq(run), eq(work), any(), any(), anyList(), anyInt(), anyInt(), anyInt())).thenAnswer(call ->
            Files.writeString(call.<Path>getArgument(3), "sheet"));
        doAnswer(call -> {
            Files.writeString(work.resolve(call.<String>getArgument(4)), "video");
            return null;
        }).when(render).render(eq(run), eq(work), eq(false), anyString(), anyString());
        var audio = mock(VideoAudioStage.class);
        var agent = mock(ShotDirectorAgent.class);
        when(agent.enabled()).thenReturn(true);
        when(agent.direct(eq(run), any(), anyString(), any(), any())).thenAnswer(call -> {
            Files.writeString(call.<Path>getArgument(3), "<html>开场镜头</html>");
            return true;
        });
        var reviewer = mock(QualityReviewer.class);
        when(reviewer.arbitrateWithJev(any(), anyString(), anyString(), anyString())).thenReturn(Boolean.TRUE);
        when(reviewer.reviewCreativeFrames(eq(run), eq("shot"), anyString(), any())).thenReturn(PASS);

        var e = assertThrows(HeronBusinessException.class, () -> new CreativeScenes(agent, reviewer, render, audio, null)
            .produce(run, work, composition, plan, director, null, null, null, null));
        assertEquals("creative_layout_invalid", e.getCode());
        assertTrue(e.getMessage().contains("errors=2"), e.getMessage());
        verifyNoInteractions(audio);
    }

    @Test
    void failedOpeningStillShootsTheTailSoTheNextRunCanReuseIt() throws Exception {
        // 开场没过就把后段丢掉，下一轮要从头重拍；先拍完落盘，续跑只重拍开场。
        var run = new ProductionRunVo(1, ProductionBizType.vibe_video, 2, 3, 1, "test", "{}");
        var first = shot("s1", 0, 6000);
        var second = shot("s2", 12_000, 18_000);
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
        var render = mock(VideoRenderStage.class, withSettings().useConstructor(processes, null, null));
        when(render.checkComposition(eq(run), eq(work), anyString())).thenReturn(JSON.readTree("{\"ok\":true}"));
        when(render.probeDuration(eq(run), any())).thenReturn(6.0);
        doAnswer(call -> {
            Files.writeString(work.resolve(call.<String>getArgument(4)), "video");
            return null;
        }).when(render).render(eq(run), eq(work), eq(false), anyString(), anyString());
        when(render.contactSheet(eq(run), eq(work), any(), any(), anyList(), anyInt(), anyInt(), anyInt())).thenAnswer(call ->
            Files.writeString(call.<Path>getArgument(3), "sheet"));
        var audio = mock(VideoAudioStage.class);
        var agent = mock(ShotDirectorAgent.class);
        when(agent.enabled()).thenReturn(true);
        when(agent.direct(eq(run), any(), anyString(), any(), any())).thenAnswer(call -> {
            Files.writeString(call.<Path>getArgument(3), "<html>镜头</html>");
            return true;
        });
        var reviewer = mock(QualityReviewer.class);
        when(reviewer.arbitrateWithJev(any(), anyString(), anyString(), anyString())).thenReturn(Boolean.TRUE);
        when(reviewer.reviewCreativeFrames(eq(run), eq("shot"), anyString(), any())).thenReturn(PASS);
        when(reviewer.reviewCreativeFrames(eq(run), eq("opening"), anyString(), any())).thenReturn("""
            {"verdict":"REJECT","dimensions":{"visualEvent":40,"composition":80,"continuity":80,"pacing":75},
            "hard":["开场主体过小"],"findings":[]}
            """);

        var error = assertThrows(HeronBusinessException.class, () -> new CreativeScenes(agent, reviewer, render, audio, null)
            .produce(run, work, composition, plan, director, null, null, null, null));
        assertEquals("failed_quality", error.getCode());
        // 后段 s2 仍被拍摄并过单镜审片：开场失败不再让已经拍过的部分白费。
        verify(reviewer, times(2)).reviewCreativeFrames(eq(run), eq("shot"), anyString(), any());
    }

    @Test
    void reviewParseFailureRetriesTheJudgeAndFailsClosedWithoutBurningShotAttempts() throws Exception {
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
        var render = mock(VideoRenderStage.class, withSettings().useConstructor(processes, null, null));
        when(render.checkComposition(eq(run), eq(work), anyString())).thenReturn(JSON.readTree("{\"ok\":true}"));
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
            Files.writeString(call.<Path>getArgument(3), "<html>开场镜头</html>");
            return true;
        });
        var reviewer = mock(QualityReviewer.class);
        when(reviewer.arbitrateWithJev(any(), anyString(), anyString(), anyString())).thenReturn(Boolean.TRUE);
        String broken = """
            {"verdict":"REPAIR","dimensions":{"visualEvent":55,"composition":82,"continuity":81,"pacing":76},
            "findings":["主体过小"] "repairTargets":[]}
            """;
        when(reviewer.reviewCreativeFrames(eq(run), eq("shot"), anyString(), any())).thenReturn(broken);
        when(reviewer.reviewCreativeFrames(eq(run), eq("opening"), anyString(), any())).thenReturn(broken);
        when(reviewer.reviewCreativeFrames(eq(run), eq("full-film"), anyString(), any())).thenReturn(PASS);

        var scenes = new CreativeScenes(agent, reviewer, render, audio, null);
        var produced = scenes.produce(run, work, composition, plan, director, null, null, null, null);

        // 解析失败只重问评委三次；镜头带声明式场景，第一次尝试即编译渲染，
        // 解析失败不消耗 attempt、agent 不该被调用。
        verify(reviewer, times(3)).reviewCreativeFrames(eq(run), eq("shot"), anyString(), any());
        verify(reviewer, times(3)).reviewCreativeFrames(eq(run), eq("opening"), anyString(), any());
        verify(agent, never()).direct(eq(run), any(), anyString(), any(), any());

        var failed = produced.reviews().stream().map(Artifact::body)
            .filter(report -> CreativeScenes.REVIEW_PARSE_FAILED.equals(report.qualityType())).toList();
        assertEquals(2, failed.size(), "镜头与开场各留一份失败报告");
        assertTrue(failed.stream().allMatch(report -> report.verdict() == Verdict.REJECT), "解析失败不得 PASS");

        // 整片模型给 PASS 也不能放行：已有范围没有有效裁决，失败关闭
        var finalReport = scenes.finalReview(run, plan, Path.of("film.png"), List.of());
        assertEquals(Verdict.REJECT, finalReport.verdict());
        assertEquals(CreativeScenes.REVIEW_PARSE_FAILED, finalReport.qualityType());
    }

    private static ShotPlan shot(String id, int start, int end, VisualAction... laterActions) {
        var scene = new CreativeSceneSpec(CreativeSceneSpec.Light.SIDE,
            List.of(new CreativeSceneSpec.Entity("sand", CreativeSceneSpec.Shape.RING, 50, 40, 80, 60,
                CreativeSceneSpec.Tone.INK, CreativeSceneSpec.Material.MATTE)),
            List.of(new CreativeSceneSpec.Action(CreativeSceneSpec.Motion.GROW, "sand", 0, 1200, 60)));
        var actions = new java.util.ArrayList<>(List.of(new VisualAction(start + 600, "沙子流失", null)));
        actions.addAll(List.of(laterActions));
        return new ShotPlan(id, start, end, "显示流失", List.of(), List.of(), "沙在流", "沙漏",
            actions, "固定", "cut", List.of(), List.of(), List.of(), "w1", scene);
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
