package org.dromara.heron.service.impl.shared.production;

import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.bo.ProductionProcessBo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.enums.ProductionBizType;
import org.dromara.heron.service.impl.shared.media.BgmCatalog;
import org.dromara.heron.service.impl.shared.media.SubtitleBurn;
import org.dromara.heron.service.impl.shared.support.ProductionArtifactService;
import org.dromara.heron.service.impl.shared.support.ProductionProcessService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.dromara.heron.domain.CreativeContracts.*;
import static org.junit.jupiter.api.Assertions.*;

/** 真 HyperFrames / FFmpeg，合成素材，不调用模型或发布出口。 */
@Tag("render")
class CreativeRenderSmokeTest {
    // Chrome 在 Windows 上可能在测试退出时仍持有渲染工作目录的句柄。
    @TempDir(cleanup = org.junit.jupiter.api.io.CleanupMode.NEVER) Path dataRoot;

    @Test
    void assemblesPreRenderedShotsAndMixesMusicWithoutVoice() throws Exception {
        var repo = Path.of("../..").toAbsolutePath().normalize();
        var properties = new HeronProductionProperties();
        properties.setDataRoot(dataRoot);
        properties.setNewsProfile(repo.resolve("data/profiles"));
        properties.setHyperframes(repo.resolve("data/tools/node_modules/hyperframes/bin/hyperframes.mjs").toString());
        properties.setGuardEnabled(false);
        var run = new ProductionRunVo(1, ProductionBizType.knowledge_explainer, 2, 3, 1, UUID.randomUUID().toString(), "{}");
        var artifacts = new ProductionArtifactService(properties, null);
        var process = new ProductionProcessService(properties, artifacts);
        var renderer = new NewsRenderStage(process, properties, artifacts);
        var work = artifacts.prepareWorkDirectory(run);
        var profile = new ProfileRegistry(properties).load(run.bizType(), "knowledge", ProfileRegistry.voice("default"));
        var composition = DirectorPipeline.prepare(work, profile);
        var shotDir = composition.resolve("shots");
        Files.createDirectories(shotDir.resolve("vendor"));
        Files.copy(composition.resolve(ProfileRegistry.GSAP), shotDir.resolve(ProfileRegistry.GSAP));
        Files.writeString(shotDir.resolve("index.html"), """
            <!doctype html><html lang="zh-CN"><head><meta charset="utf-8"><title>测试镜头</title>
            <script src="vendor/gsap.min.js"></script><style>body{margin:0} #root{width:100%;height:100%;background:#263950}
            #dot{position:absolute;top:400px;left:300px;width:130px;height:130px;background:#ebebeb}</style></head>
            <body><div id="root" data-composition-id="shot" data-width="1080" data-height="1920" data-duration="1"><div id="dot"></div></div>
            <script>window.__timelines=window.__timelines||{};window.__timelines.shot=gsap.timeline({paused:true}).to('#dot',{x:500,duration:1},0);</script></body></html>
            """);
        renderer.checkComposition(run, work, "composition/shots");
        renderer.render(run, work, false, "composition/shots", "composition/shots/s1.mp4");
        source(run, work, process, "color=c=0xe9ab63:s=1080x1920:r=30:d=1", "composition/shots/s2.mp4", List.of("-c:v", "libx264", "-pix_fmt", "yuv420p"));
        Path music = work.resolve("test.mp3");
        source(run, work, process, "sine=frequency=340:duration=3", "test.mp3", List.of("-c:a", "libmp3lame"));
        var board = new Storyboard(VideoSpec.VERTICAL_NO_VOICE, List.of(shot("s1", 0, 1000), shot("s2", 1000, 2000)));
        renderer.writeSilentAudio(run, work, composition.resolve("narration.mp3"), 2);
        Files.writeString(composition.resolve("index.html"), CreativeTimeline.html(board.shots(), 2000));
        Files.writeString(composition.resolve("index.motion.json"), """
            {"duration":2,"assertions":[{"kind":"appearsBy","selector":"#aigc-badge","bySec":0.2},{"kind":"staysInFrame","selector":"#aigc-badge"}]}
            """);
        var check = renderer.checkComposition(run, work, "composition");
        assertTrue(check.path("ok").asBoolean(false), check::toString);
        renderer.render(run, work, false, "composition", "raw.mp4");
        var subtitles = SubtitleBurn.prepare(work, composition, CreativeTimeline.vtt(board));
        var track = new BgmCatalog.Track("test", "test.mp3", 1, java.util.Set.of(), java.util.Set.of(), java.util.Set.of());
        var mixed = new NewsAudioStage(process, properties).mixAndTag(run, work, CreativeTimeline.spans(board).getLast(), null,
            subtitles, new BgmCatalog.Pick(track, music, "test", Map.of()), true);
        assertFalse((Boolean) mixed.gate().measured().get("voiceEnabled"));
        assertFalse((Boolean) mixed.gate().measured().get("bgmDropped"));
        assertEquals(2, renderer.probeDuration(run, mixed.finalFile()), .05);
        assertTrue(renderer.aigcMetadataGate(run, mixed.finalFile()).passed());
        assertTrue(SubtitleBurn.verify(process, run, work, "raw.mp4", "final.mp4", subtitles).passed());
        Files.copy(work.resolve("raw.mp4"), work.resolve("opening-raw.mp4"));
        var opening = new NewsAudioStage(process, properties).mixOpening(run, work, 2000, music, null, subtitles);
        assertEquals(2, renderer.probeDuration(run, opening), .05);
        assertTrue(SubtitleBurn.verify(process, run, work, "opening-raw.mp4", "opening.mp4", subtitles).passed());
        // 卡点闸：两个镜头在 1 秒处硬切，实测切换点应落回分镜起点。
        var beat = CreativeBeatCheck.gate(process, run, work, "raw.mp4", List.of(0L, 1000L));
        assertTrue(beat.passed(), beat.reason());
        assertEquals(1, beat.measured().get("plannedCuts"));
        assertEquals(1, beat.measured().get("matchedCuts"));

        var creativeShot = CreativeSceneCompilerTest.shot(new org.dromara.heron.domain.CreativeSceneSpec.Action(
            org.dromara.heron.domain.CreativeSceneSpec.Motion.REPLICATE, "seed", 0, 2100, 90));
        Files.writeString(shotDir.resolve("tokens.css"), Files.readString(composition.resolve("tokens.css"))
            + "\n:root{--bg:#141c2c;--fg:#f4e6ca;--accent:#f2a35a}\n");
        Files.writeString(shotDir.resolve("index.html"), CreativeSceneCompiler.compile(creativeShot).html());
        renderer.checkComposition(run, work, "composition/shots");
        renderer.render(run, work, false, "composition/shots", "composition/shots/s1.mp4");
        var shots = List.of(shot("s1", 0, 3000, "wipe"), shot("s2", 3000, 4000));
        renderer.writeSilentAudio(run, work, composition.resolve("narration.mp3"), 4);
        Files.delete(composition.resolve("index.motion.json"));
        Files.writeString(composition.resolve("index.html"), CreativeTimeline.html(shots, 4000));
        renderer.checkComposition(run, work, "composition");
        renderer.render(run, work, false, "composition", "scene-wipe.mp4");
        assertEquals(4, renderer.probeDuration(run, work.resolve("scene-wipe.mp4")), .05);
        var snapshot = process.run(run, new ProductionProcessBo("ffmpeg", List.of("-y", "-v", "error", "-ss", "3",
            "-i", "scene-wipe.mp4", "-frames:v", "1", "wipe.png"), work, Duration.ofSeconds(30)));
        assertEquals(0, snapshot.exitCode(), snapshot.stderr());
        int pixel = javax.imageio.ImageIO.read(work.resolve("wipe.png").toFile()).getRGB(540, 960);
        assertTrue((pixel >> 16 & 255) < 45, "切点中间应是遮罩，R=" + (pixel >> 16 & 255));
    }

    private static void source(ProductionRunVo run, Path work, ProductionProcessService processes, String filter, String output,
                               List<String> codec) {
        var command = new java.util.ArrayList<>(List.of("-v", "error", "-y", "-f", "lavfi", "-i", filter));
        command.addAll(codec);
        command.add(output);
        var result = processes.run(run, new ProductionProcessBo("ffmpeg", command, work, Duration.ofSeconds(30)));
        assertEquals(0, result.exitCode(), result.stderr());
    }

    private static ShotPlan shot(String id, int start, int end) {
        return shot(id, start, end, "cut");
    }

    private static ShotPlan shot(String id, int start, int end, String transition) {
        return new ShotPlan(id, start, end, "测试", List.of(), List.of(), "字幕测试", "构图", List.of(), "固定",
            transition, List.of(), List.of(), List.of(), "w1");
    }
}
