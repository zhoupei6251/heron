package org.dromara.heron.kernel.visual;

import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.visual.VisualDatum;
import org.dromara.heron.domain.visual.VisualProvenance;
import org.dromara.heron.domain.visual.VisualRenderResult;
import org.dromara.heron.domain.visual.VisualSpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("共享程序化绘图渲染器：真实 Node 脚本、溯源与失败映射")
class VisualRendererRegressionTest {

    private static final Path RENDERER_SCRIPT = resolveRendererScript();

    @TempDir
    Path tempDir;

    private static Path resolveRendererScript() {
        Path dir = Path.of("").toAbsolutePath().normalize();
        for (int i = 0; i < 6 && dir != null; i++) {
            Path candidate = dir.resolve("data/tools/visual/render.mjs");
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("找不到 data/tools/visual/render.mjs，cwd=" + Path.of("").toAbsolutePath());
    }

    private static VisualDatum datum(String key, String label, String value, String unit, String ref) {
        return new VisualDatum(key, label, value, unit, ref);
    }

    private static VisualSpec chartSpec() {
        return new VisualSpec("chart", "plain-sketch", "16:9", "2026 年新能源装机规模", "单位：GW",
            List.of(
                datum("c1", "光伏", "420", "GW", "claim-1"),
                datum("c2", "风电", "310", "GW", "claim-2"),
                datum("c3", "水电", "120", "GW", "claim-3"),
                datum("c4", "核电", "60", "GW", "claim-4")),
            42L);
    }

    private static Function<String, Set<String>> lookupFor(VisualSpec spec) {
        Map<String, Set<String>> numbers = new LinkedHashMap<>();
        for (VisualDatum datum : spec.data()) {
            if (datum.ref() != null && !datum.ref().isBlank()) {
                numbers.put(datum.ref(), Set.of(datum.value()));
            }
        }
        return numbers::get;
    }

    @Test
    @DisplayName("真实 Node 脚本渲染 chart：产物齐全、spec.json 覆盖、溯源与质量闸通过")
    void rendersChartWithRealScript() throws IOException {
        Path outDir = tempDir.resolve("chart-out");
        Files.createDirectories(outDir);
        Files.writeString(outDir.resolve("spec.json"), "stale-spec", StandardCharsets.UTF_8);
        Files.writeString(outDir.resolve("image.png"), "stale-png", StandardCharsets.UTF_8);

        VisualSpec spec = chartSpec();
        VisualRenderer renderer = new VisualRenderer("node", RENDERER_SCRIPT.toString());
        VisualRenderResult result = renderer.render(spec, outDir);

        for (String name : List.of("image.png", "source.svg", "manifest.json", "spec.json")) {
            assertTrue(Files.isRegularFile(outDir.resolve(name)), "缺少产物：" + name);
        }
        String specJson = Files.readString(outDir.resolve("spec.json"), StandardCharsets.UTF_8);
        assertFalse(specJson.contains("stale-spec"), "spec.json 应被覆盖");
        assertTrue(specJson.contains("\"chart\""), "spec.json 应包含 kind");
        assertTrue(specJson.contains("\"2026 年新能源装机规模\"") || specJson.contains("2026"), "spec.json 应包含 title");

        assertEquals(1920, result.width());
        assertEquals(1080, result.height());
        byte[] png = result.png();
        assertTrue(png.length > 1000, "PNG 字节过小");
        assertEquals((byte) 0x89, png[0]);
        assertEquals('P', png[1]);
        assertEquals('N', png[2]);
        assertEquals('G', png[3]);
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(png));
        assertNotNull(decoded, "PNG 应可解码");
        assertEquals(1920, decoded.getWidth());
        assertEquals(1080, decoded.getHeight());

        String svg = result.svg();
        assertNotNull(svg);
        assertTrue(svg.contains("<svg"), "应输出 SVG 源");
        assertTrue(svg.contains("NotoSansSC"), "SVG 应引用仓库中文字体");
        assertTrue(svg.contains("<tspan"), "SVG 应包含文字排版");

        Map<String, Object> manifest = result.manifest();
        assertEquals("chart-v1", manifest.get("templateId"));
        assertEquals("visual-renderer/1", manifest.get("rendererVersion"));
        assertEquals("plain-sketch", manifest.get("theme"));
        assertEquals(Boolean.FALSE, manifest.get("overflow"));
        assertEquals(Boolean.FALSE, manifest.get("clipped"));

        VisualProvenance provenance = result.provenance();
        assertNotNull(provenance);
        assertEquals("programmatic", provenance.provider());
        assertEquals(VisualProvenance.PROVIDER, provenance.provider());
        assertEquals("chart", provenance.kind());
        assertEquals("chart-v1", provenance.template());
        assertEquals("visual-renderer/1", provenance.rendererVersion());
        assertEquals("plain-sketch", provenance.theme());
        assertEquals(42L, provenance.seed());
        assertEquals(List.of("claim-1", "claim-2", "claim-3", "claim-4"), provenance.refs());
        assertTrue(provenance.specHash().matches("[0-9a-f]{64}"), "specHash 应为 sha256 hex");
        assertEquals(DigestUtil.sha256Hex(specJson.getBytes(StandardCharsets.UTF_8)), provenance.specHash());

        VisualGate.Result gate = VisualGate.check(spec, result, lookupFor(spec));
        assertTrue(gate.pass(), () -> "真实渲染结果应通过质量闸：" + gate.findings());
        assertTrue(gate.findings().isEmpty());
    }

    @Test
    @DisplayName("7 个模板经真实 Node 渲染器全部产出且可过质量闸")
    void rendersAllTemplates() {
        List<VisualSpec> specs = List.of(
            new VisualSpec("chart", "plain-sketch", "16:9", "装机规模", "单位：GW",
                List.of(datum("c1", "光伏", "10", "GW", "r-1"), datum("c2", "风电", "20", "GW", "r-2")), 1L),
            new VisualSpec("comparison", "flat-editorial", "4:3", "路线对比", "两种方案",
                List.of(datum("c1", "方案甲", "300", "Wh/kg", "r-1"), datum("c2", "方案乙", "180", "Wh/kg", "r-2")), 2L),
            new VisualSpec("process", "warm-watercolor", "1:1", "发布流程", "两步说明",
                List.of(datum("s1", "取材", "收集公开数据", "", "r-1"), datum("s2", "发布", "人工确认后交付", "", "r-2")), 3L),
            new VisualSpec("timeline", "editorial-ink", "9:16", "时间轴", "关键节点",
                List.of(datum("t1", "1769", "瓦特改良蒸汽机", "", "r-1"), datum("t2", "1879", "爱迪生发明电灯", "", "r-2")), 4L),
            new VisualSpec("diagram", "isometric-diagram", "16:9", "结构示意", "两节点关系",
                List.of(datum("n1", "采集", "输入", "", "r-1"), datum("n2", "分发", "出口", "", "r-2")), 5L),
            new VisualSpec("knowledge_card", "warm-watercolor", "4:3", "知识卡", "两个要点",
                List.of(datum("k1", "循环寿命", "6000", "次", "r-1"), datum("k2", "往返效率", "92", "%", "r-2")), 6L),
            new VisualSpec("concept_illustration", "editorial-ink", "1:1", "概念插画", "两个维度",
                List.of(datum("k1", "光伏", "42", "%", "r-1"), datum("k2", "风电", "31", "%", "r-2")), 7L));
        VisualRenderer renderer = new VisualRenderer("node", RENDERER_SCRIPT.toString());
        for (VisualSpec spec : specs) {
            Path outDir = tempDir.resolve("kind-" + spec.kind());
            VisualRenderResult result = renderer.render(spec, outDir);
            int[] expected = VisualSpecs.expectedDimensions(spec.aspect());
            assertEquals(expected[0], result.width(), spec.kind() + " 宽度");
            assertEquals(expected[1], result.height(), spec.kind() + " 高度");
            assertEquals("programmatic", result.provenance().provider());
            assertEquals(spec.kind(), result.provenance().kind());
            assertEquals(spec.theme(), result.provenance().theme());
            assertEquals("visual-renderer/1", result.provenance().rendererVersion());
            assertEquals(Boolean.FALSE, result.manifest().get("overflow"), spec.kind() + " overflow");
            assertEquals(Boolean.FALSE, result.manifest().get("clipped"), spec.kind() + " clipped");
            assertTrue(result.svg().contains("<svg"), spec.kind() + " SVG");
            assertTrue(Files.isRegularFile(outDir.resolve("image.png")), spec.kind() + " PNG");

            VisualGate.Result gate = VisualGate.check(spec, result, lookupFor(spec));
            assertTrue(gate.pass(), () -> spec.kind() + " 质量闸失败：" + gate.findings());
        }
    }

    @Test
    @DisplayName("非法规格在启动 Node 前被拒：409 visual_spec_invalid")
    void rejectsInvalidSpecBeforeProcess() {
        VisualRenderer renderer = new VisualRenderer("node", RENDERER_SCRIPT.toString());

        VisualSpec badKind = new VisualSpec("atmosphere", "plain-sketch", "16:9", "氛围图", "",
            List.of(datum("c1", "指标", "42", "", "claim-1")), 1L);
        HeronBusinessException kindError = assertThrows(HeronBusinessException.class,
            () -> renderer.render(badKind, tempDir.resolve("bad-kind")));
        assertEquals(409, kindError.getStatus());
        assertEquals("visual_spec_invalid", kindError.getCode());
        assertTrue(kindError.getMessage().contains("kind"));
        assertFalse(Files.exists(tempDir.resolve("bad-kind")), "规格校验失败不应创建工作目录");

        VisualSpec missingRef = new VisualSpec("chart", "plain-sketch", "16:9", "图表", "",
            List.of(new VisualDatum("c1", "指标", "42", "", "")), 1L);
        HeronBusinessException refError = assertThrows(HeronBusinessException.class,
            () -> renderer.render(missingRef, tempDir.resolve("bad-ref")));
        assertEquals(409, refError.getStatus());
        assertEquals("visual_spec_invalid", refError.getCode());
        assertTrue(refError.getMessage().contains("c1"));
        assertTrue(refError.getMessage().contains("ref"));
    }

    @Test
    @DisplayName("进程失败/缺产物/无法启动映射为 503 visual_render_failed 且带可读原因")
    void mapsRenderFailures() throws IOException {
        VisualSpec spec = chartSpec();

        Path failScript = tempDir.resolve("fail.mjs");
        Files.writeString(failScript,
            "process.stderr.write('boom-stderr-中文\\n');\nprocess.exit(3);\n",
            StandardCharsets.UTF_8);
        VisualRenderer failing = new VisualRenderer("node", failScript.toString());
        HeronBusinessException failed = assertThrows(HeronBusinessException.class,
            () -> failing.render(spec, tempDir.resolve("failed-out")));
        assertEquals(503, failed.getStatus());
        assertEquals("visual_render_failed", failed.getCode());
        assertTrue(failed.getMessage().contains("退出码 3"));
        assertTrue(failed.getMessage().contains("boom-stderr-中文"), failed.getMessage());

        Path emptyScript = tempDir.resolve("empty.mjs");
        Files.writeString(emptyScript, "process.stdout.write('done-no-artifacts\\n');\n",
            StandardCharsets.UTF_8);
        VisualRenderer empty = new VisualRenderer("node", emptyScript.toString());
        HeronBusinessException missing = assertThrows(HeronBusinessException.class,
            () -> empty.render(spec, tempDir.resolve("missing-out")));
        assertEquals(503, missing.getStatus());
        assertEquals("visual_render_failed", missing.getCode());
        assertTrue(missing.getMessage().contains("产物缺失"));
        assertTrue(missing.getMessage().contains("image.png"));
        assertTrue(missing.getMessage().contains("done-no-artifacts"));

        VisualRenderer noNode = new VisualRenderer("definitely-not-a-real-node-binary-heron-xyz",
            RENDERER_SCRIPT.toString());
        HeronBusinessException startFailure = assertThrows(HeronBusinessException.class,
            () -> noNode.render(spec, tempDir.resolve("no-node-out")));
        assertEquals(503, startFailure.getStatus());
        assertEquals("visual_render_failed", startFailure.getCode());
        assertTrue(startFailure.getMessage().contains("无法启动"));
    }
}
