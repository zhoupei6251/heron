package org.dromara.heron.video.pipeline;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.creative.*;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.visual.VisualDatum;
import org.dromara.heron.domain.visual.VisualProvenance;
import org.dromara.heron.domain.visual.VisualRenderResult;
import org.dromara.heron.domain.visual.VisualSpec;
import org.dromara.heron.domain.vo.ProductionProcessVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.support.ProductionProcessService;
import org.dromara.heron.kernel.visual.VisualRenderer;
import org.dromara.heron.video.director.ProfileRegistry;
import org.dromara.heron.video.director.ShotDirectorAgent;
import org.dromara.heron.video.quality.QualityReviewer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.dromara.heron.domain.creative.CreativeContracts.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 视频线按需静态信息图资产：声明、渲染、闸检、清单溯源与失败回退。 */
class VideoVisualAssetRegressionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PASS = """
        {"verdict":"PASS","dimensions":{"visualEvent":85,"composition":85,"continuity":85,"pacing":85}}
        """;

    @TempDir
    Path work;

    @Test
    void legacyShotPlanJsonRoundTripsWithoutVisualSpec() {
        var legacy = new ShotPlan("s1", 0, 6000, "理解倍增", List.of("f1"), List.of("b1"), "字幕", "构图",
            List.of(new VisualAction(600, "翻倍", null)), "固定", "cut", List.of(), List.of(), List.of(), "w1");
        String json = JSON.writeValueAsString(legacy);
        assertFalse(json.contains("visualSpec"), "旧镜头不写 visualSpec：" + json);
        var back = JSON.readValue(json, ShotPlan.class);
        assertEquals(legacy, back);
        assertNull(back.visualSpec());
    }

    @Test
    void newShotPlanJsonRoundTripsWithVisualSpecAndKeepsOldConstructor() {
        VisualSpec spec = new VisualSpec("chart", "flat-editorial", "9:16", "增长对比", "同比 42%",
            List.of(new VisualDatum("a", "标签", "42", "%", "f1")), 7L);
        var shot = new ShotPlan("s1", 0, 6000, "理解倍增", List.of("f1"), List.of("b1"), "字幕", "构图",
            List.of(new VisualAction(600, "翻倍", null)), "固定", "cut", List.of(), List.of(), List.of(), "w1",
            null, List.of(), "只上字", spec);
        String json = JSON.writeValueAsString(shot);
        assertTrue(json.contains("\"visualSpec\""), json);
        var back = JSON.readValue(json, ShotPlan.class);
        assertEquals(shot, back);
        assertEquals(spec, back.visualSpec());
        assertEquals("42", back.visualSpec().data().getFirst().value());

        // 旧 18 参构造器（末位画法）继续可用，visualSpec 为空。
        var old = new ShotPlan("s2", 6000, 12_000, "理解倍增", List.of("f1"), List.of("b1"), "字幕", "构图",
            List.of(new VisualAction(6600, "翻倍", null)), "固定", "cut", List.of(), List.of(), List.of(), "w1",
            null, List.of(), "照着句子画");
        assertNull(old.visualSpec());
        assertFalse(JSON.writeValueAsString(old).contains("visualSpec"));
    }

    @Test
    void normalizesFlatAndNestedVisualSpecDeclarations() {
        JsonNode tree = JSON.readTree("""
            [
              {"shotId":"s1","visualKind":"CHART","visualTitle":"收入对比","visualData":[
                 {"key":"a","label":"A","value":42,"unit":"%","ref":"f1"}],"visualSeed":9},
              {"shotId":"s2","visualSpec":{"kind":"timeline","theme":"","title":"时间轴","data":[
                 {"label":"2020","value":"10","ref":"f1","extra":"x"}],"frog":true}},
              {"shotId":"s3","caption":"不用资产"}
            ]
            """);
        CreativeDirector.normalizeShotVisualSpecs(tree);

        JsonNode s1 = tree.get(0);
        assertFalse(s1.has("visualKind"), "扁平字段归一后移除：" + s1);
        assertFalse(s1.has("visualData"), "扁平字段归一后移除：" + s1);
        assertEquals("chart", s1.path("visualSpec").path("kind").asString());
        assertEquals("flat-editorial", s1.path("visualSpec").path("theme").asString());
        assertEquals("9:16", s1.path("visualSpec").path("aspect").asString());
        assertEquals("收入对比", s1.path("visualSpec").path("title").asString());
        assertEquals("42", s1.path("visualSpec").path("data").get(0).path("value").asString());
        assertEquals("f1", s1.path("visualSpec").path("data").get(0).path("ref").asString());
        assertEquals(9L, s1.path("visualSpec").path("seed").asLong());

        JsonNode s2 = tree.get(1).path("visualSpec");
        assertEquals("timeline", s2.path("kind").asString());
        assertEquals("flat-editorial", s2.path("theme").asString(), "空主题取默认");
        assertFalse(s2.has("frog"), "未知字段不进入 VisualSpec：" + s2);
        assertFalse(s2.path("data").get(0).has("extra"), "数据项只保留键/标签/值/单位/ref");
        assertEquals("10", s2.path("data").get(0).path("value").asString());
        assertEquals("", s2.path("data").get(0).path("unit").asString());

        assertFalse(tree.get(2).has("visualSpec"), "未声明的旧镜头不补造字段");
        assertEquals("不用资产", tree.get(2).path("caption").asString());
    }

    @Test
    void numbersByRefReadsFrozenFactsAndEvidenceAndReturnsNullForUnknown() {
        var knowledge = new KnowledgeBrief("主题", "问题", "主张",
            List.of(new Fact("f1", "收入增长 42%，达到 1,200 万元", List.of("e1")),
                new Fact("f2", "没有数字的事实", List.of())),
            List.of(new Evidence("e1", "https://example.org/a", "同比增长 42%"),
                new Evidence("e2", "manual:abc", "下降 -3.5%")),
            List.of());
        var numbers = ShotVisualAssets.numbersByRef(knowledge);
        assertTrue(numbers.apply("f1").contains("42"), numbers.apply("f1").toString());
        assertTrue(numbers.apply("f1").contains("42%"));
        assertTrue(numbers.apply("f1").contains("1,200"));
        assertTrue(numbers.apply("f1").contains("1200"));
        assertTrue(numbers.apply("e1").contains("42"));
        assertTrue(numbers.apply("e2").contains("-3.5"));
        assertTrue(numbers.apply("e2").contains("-3.5%"));
        assertNotNull(numbers.apply("f2"), "存在但无数字的 fact 返回空集合而非 null");
        assertTrue(numbers.apply("f2").isEmpty());
        assertNull(numbers.apply("f9"), "不存在的 ref 返回 null");
        assertNull(numbers.apply(""));
        assertNull(numbers.apply(null));
        assertNull(ShotVisualAssets.numbersByRef(null).apply("f1"));
    }

    @Test
    void rendersDeclaredVisualAssetThroughGateAndRegistersManifestAndProvenance() throws Exception {
        var knowledge = knowledge();
        var spec = chartSpec("42", "%", "f1");
        var visuals = mock(VisualRenderer.class);
        when(visuals.render(eq(spec), any())).thenReturn(renderResult(spec));
        var opening = renderOpening(shot("s1", spec), knowledge, visuals);

        assertEquals(1, opening.scenes().size());
        var manifest = opening.scenes().getFirst().body();
        assertEquals("SCENE_SPEC", manifest.implementationType());
        assertTrue(manifest.assetIds().contains("visual:s1"), "镜头清单登记静态资产 ref：" + manifest.assetIds());
        Path assetDir = work.resolve("composition/shots/assets/visual/s1");
        assertTrue(Files.isRegularFile(assetDir.resolve("image.png")));
        assertTrue(Files.isRegularFile(assetDir.resolve("source.svg")));
        assertTrue(Files.isRegularFile(assetDir.resolve("provenance.json")));
        assertTrue(Files.isRegularFile(work.resolve("creative-staging/s1/assets/visual/s1/image.png")),
            "候选镜头目录同步资产，供 HTML 相对路径引用");
        var provenance = JSON.readTree(Files.readString(assetDir.resolve("provenance.json")));
        assertEquals("programmatic", provenance.path("provider").asString());
        assertEquals("f1", provenance.path("refs").get(0).asString());

        var manifestJson = JSON.readTree(VideoDeliveryOrchestrator.assetManifest(
            work.resolve("composition"), JSON.createObjectNode(), List.of(), null));
        assertEquals("s1", manifestJson.path("visualAssets").get(0).path("shotId").asString());
        assertEquals("shots/assets/visual/s1/image.png",
            manifestJson.path("visualAssets").get(0).path("image").asString());
        assertEquals("programmatic",
            manifestJson.path("visualAssets").get(0).path("provenance").path("provider").asString());
        assertTrue(manifestJson.path("files").valueStream().anyMatch(file ->
            "shots/assets/visual/s1/image.png".equals(file.path("path").asString())), "资产文件随清单哈希落盘");
    }

    @Test
    void gateRejectsUnboundNumberAndFallsBackToSceneSpec() throws Exception {
        var knowledge = knowledge();
        // 冻结事实写的是 42%，镜头声明的数据卡写 99：数字无绑定，闸拒收后回退现有声明式镜头。
        var spec = chartSpec("99", "%", "f1");
        var visuals = mock(VisualRenderer.class);
        when(visuals.render(eq(spec), any())).thenReturn(renderResult(spec));
        var opening = renderOpening(shot("s1", spec), knowledge, visuals);

        verify(visuals).render(eq(spec), any());
        assertEquals(1, opening.scenes().size(), "不因静态资产被拒而中断整片");
        var manifest = opening.scenes().getFirst().body();
        assertEquals("SCENE_SPEC", manifest.implementationType());
        assertFalse(manifest.assetIds().contains("visual:s1"), "被拒资产不能塞进镜头清单");
        assertFalse(Files.exists(work.resolve("composition/shots/assets/visual/s1")), "被拒资产不落到成品目录");
        assertTrue(Files.isRegularFile(work.resolve("composition/shots/s1.mp4")), "仍产出原有镜头");
    }

    @Test
    void rendererFailureFallsBackToExistingShotPath() throws Exception {
        var knowledge = knowledge();
        var spec = chartSpec("42", "%", "f1");
        var visuals = mock(VisualRenderer.class);
        when(visuals.render(eq(spec), any()))
            .thenThrow(new HeronBusinessException(503, "visual_render_failed", "node render failed"));
        var opening = renderOpening(shot("s1", spec), knowledge, visuals);

        verify(visuals).render(eq(spec), any());
        assertEquals(1, opening.scenes().size());
        var manifest = opening.scenes().getFirst().body();
        assertEquals("SCENE_SPEC", manifest.implementationType());
        assertFalse(manifest.assetIds().contains("visual:s1"));
        assertFalse(Files.exists(work.resolve("composition/shots/assets/visual/s1")));
        assertTrue(Files.isRegularFile(work.resolve("composition/shots/s1.mp4")));
    }

    @Test
    void missingRendererAndLegacyShotKeepOldBehavior() throws Exception {
        var knowledge = knowledge();
        // 无渲染器 bean：声明了 visualSpec 也回退，不抛错。
        assertNull(ShotVisualAssets.prepare(work, work.resolve("shots-direct"), shot("s1", chartSpec("42", "%", "f1")),
            knowledge, null));
        assertFalse(Files.exists(work.resolve("shots-direct/assets/visual/s1")));

        // 旧 shot 没有 visualSpec：渲染器完全不被调用，产物与旧路径一致。
        var visuals = mock(VisualRenderer.class);
        var legacyShot = new ShotPlan("s1", 0, 6000, "显示流失", List.of(), List.of(), "沙在流", "沙漏",
            List.of(new VisualAction(600, "沙子流失", null)), "固定", "cut", List.of(), List.of(), List.of(), "w1",
            scene());
        var opening = renderOpening(legacyShot, knowledge, visuals);
        verify(visuals, never()).render(any(), any());
        assertEquals("SCENE_SPEC", opening.scenes().getFirst().body().implementationType());
        assertFalse(opening.scenes().getFirst().body().assetIds().contains("visual:s1"));
        assertFalse(Files.exists(work.resolve("composition/shots/assets/visual/s1")));
    }

    private static KnowledgeBrief knowledge() {
        return new KnowledgeBrief("收入", "为什么增长？", "同比大幅增长",
            List.of(new Fact("f1", "收入同比增长 42%", List.of("e1"))),
            List.of(new Evidence("e1", "https://example.org/report", "收入同比增长 42%")), List.of());
    }

    private static VisualSpec chartSpec(String value, String unit, String ref) {
        return new VisualSpec("chart", "flat-editorial", "9:16", "收入增长", "同比 " + value + unit,
            List.of(new VisualDatum("rev", "收入", value, unit, ref)), 11L);
    }

    private static CreativeSceneSpec scene() {
        return new CreativeSceneSpec(CreativeSceneSpec.Light.SIDE,
            List.of(new CreativeSceneSpec.Entity("sand", CreativeSceneSpec.Shape.RING, 50, 40, 80, 60,
                CreativeSceneSpec.Tone.INK, CreativeSceneSpec.Material.MATTE)),
            List.of(new CreativeSceneSpec.Action(CreativeSceneSpec.Motion.GROW, "sand", 0, 1200, 60)));
    }

    private static ShotPlan shot(String id, VisualSpec spec) {
        return new ShotPlan(id, 0, 6000, "显示流失", List.of("f1"), List.of(), "沙在流", "沙漏",
            List.of(new VisualAction(600, "沙子流失", null)), "固定", "cut", List.of(), List.of(), List.of(), "w1",
            scene(), List.of(), "照着句子画", spec);
    }

    private CreativeScenes.OpeningState renderOpening(ShotPlan shot, KnowledgeBrief knowledge,
                                                       VisualRenderer visuals) throws Exception {
        var run = new ProductionRunVo(1, ProductionBizType.vibe_video, 2, 3, 1, "test", "{}");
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
        when(audio.mixOpening(eq(run), eq(work), eq(12_000), isNull(), isNull(), isNull()))
            .thenReturn(work.resolve("opening.mp4"));
        var agent = mock(ShotDirectorAgent.class);
        when(agent.enabled()).thenReturn(true);
        var reviewer = mock(QualityReviewer.class);
        when(reviewer.arbitrateWithJev(any(), anyString(), anyString(), anyString())).thenReturn(Boolean.TRUE);
        when(reviewer.reviewCreativeFrames(eq(run), eq("shot"), anyString(), any())).thenReturn(PASS);
        when(reviewer.reviewCreativeFrames(eq(run), eq("opening"), anyString(), any())).thenReturn(PASS);

        var plan = plan(shot, knowledge);
        var scenes = new CreativeScenes(agent, reviewer, render, audio, null, false, null, null, visuals);
        return scenes.renderOpening(run, work, composition, plan, null, null, null, null, null);
    }

    private static CreativeDirector.Plan plan(ShotPlan shot, KnowledgeBrief knowledge) {
        var visual = new VisualBible("测试", List.of(), "#142030 / #f8f0df / #efbe50", "黑体", "沙粒", "侧光", "固定",
            "流动", "居中", "同一沙漏", List.of(new World("w1", "暗室", "#142030 / #f8f0df / #efbe50", "侧光", "沙粒", "静")),
            List.of(), List.of());
        var music = new MusicMap("test", "local:test", "CC0-1.0", "preview", 120, 6000, List.of(), List.of(), List.of());
        var creative = new CreativeBrief("收入为什么增长？", "只是运气", "收入同比增长 42%", "比较", "收入柱", "刻痕",
            6000, List.of(), null);
        return new CreativeDirector.Plan(new CreativeDirector.Direction(freeze("KnowledgeBrief", knowledge, "k", List.of()),
            freeze("CreativeBrief", creative, "c", List.of())), freeze("VisualBible", visual, "v", List.of()),
            freeze("MusicMap", music, "m", List.of()),
            freeze("Storyboard", new Storyboard(VideoSpec.VERTICAL_NO_VOICE, List.of(shot)), "s", List.of()));
    }

    private static VisualRenderResult renderResult(VisualSpec spec) throws IOException {
        int width = 1080;
        int height = 1920;
        byte[] png = png(width, height);
        List<String> refs = spec.data().stream().map(VisualDatum::ref).filter(ref -> ref != null && !ref.isBlank())
            .distinct().toList();
        String template = spec.kind() + "-v1";
        var provenance = new VisualProvenance("programmatic", spec.kind(), template, "1.0.0", spec.theme(),
            "hash-" + spec.title(), spec.seed(), refs);
        Map<String, Object> manifest = Map.ofEntries(
            Map.entry("templateId", template), Map.entry("rendererVersion", "visual-renderer/1"),
            Map.entry("kind", spec.kind()), Map.entry("theme", spec.theme()), Map.entry("aspect", spec.aspect()),
            Map.entry("width", width), Map.entry("height", height), Map.entry("overflow", false),
            Map.entry("clipped", false), Map.entry("seed", spec.seed()), Map.entry("issues", List.of()));
        return new VisualRenderResult(png, "<svg/>", provenance, width, height, manifest);
    }

    private static byte[] png(int width, int height) throws IOException {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int r = (x * 3 + y) & 0xff;
                int g = (x + y * 5) & 0xff;
                int b = (x * 7 + y * 2) & 0xff;
                image.setRGB(x, y, (r << 16) | (g << 8) | b);
            }
        }
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
