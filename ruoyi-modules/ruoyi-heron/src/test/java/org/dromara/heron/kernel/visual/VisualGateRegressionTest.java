package org.dromara.heron.kernel.visual;

import org.dromara.heron.domain.visual.VisualDatum;
import org.dromara.heron.domain.visual.VisualProvenance;
import org.dromara.heron.domain.visual.VisualRenderResult;
import org.dromara.heron.domain.visual.VisualSpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("共享程序化绘图质量闸：空白图、尺寸、溢出、溯源与数据绑定")
class VisualGateRegressionTest {

    private static final Map<String, byte[]> PNG_CACHE = new HashMap<>();

    private static byte[] encode(BufferedImage image) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            assertTrue(ImageIO.write(image, "png", out), "测试 PNG 编码失败");
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] validPng(int width, int height) {
        return PNG_CACHE.computeIfAbsent("valid-" + width + "x" + height, key -> {
            BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = image.createGraphics();
            try {
                g.setColor(new Color(0xf7f3e8));
                g.fillRect(0, 0, width, height);
                for (int i = 0; i < 12; i++) {
                    g.setColor(new Color(20 + i * 17, 40 + (i * 29) % 180, 80 + (i * 37) % 160, 255));
                    int x = 40 + i * Math.max(20, width / 16);
                    int y = 60 + (i % 3) * Math.max(20, height / 8);
                    g.fillRect(x, y, Math.max(16, width / 24), Math.max(16, height / 14));
                }
            } finally {
                g.dispose();
            }
            return encode(image);
        });
    }

    private static byte[] solidPng(int width, int height, Color color, boolean transparent) {
        String key = "solid-" + width + "x" + height + "-" + color.getRGB() + "-" + transparent;
        return PNG_CACHE.computeIfAbsent(key, ignored -> {
            BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = image.createGraphics();
            try {
                if (!transparent) {
                    g.setColor(color);
                    g.fillRect(0, 0, width, height);
                }
            } finally {
                g.dispose();
            }
            return encode(image);
        });
    }

    private static VisualDatum datum(String key, String label, String value, String unit, String ref) {
        return new VisualDatum(key, label, value, unit, ref);
    }

    private static VisualSpec chartSpec(String key, String value, String ref) {
        return new VisualSpec("chart", "plain-sketch", "16:9", "测试图表", "",
            List.of(datum(key, "指标", value, "", ref)), 42L);
    }

    private static VisualProvenance provenanceFor(VisualSpec spec) {
        return new VisualProvenance(VisualProvenance.PROVIDER, spec.kind(), spec.kind() + "-v1",
            "visual-renderer/1", spec.theme(), "hash", spec.seed(), VisualSpecs.refs(spec));
    }

    private static Map<String, Object> manifest() {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("templateId", "chart-v1");
        manifest.put("rendererVersion", "visual-renderer/1");
        manifest.put("theme", "plain-sketch");
        manifest.put("width", 1920);
        manifest.put("height", 1080);
        manifest.put("overflow", false);
        manifest.put("clipped", false);
        return manifest;
    }

    private static VisualRenderResult result(VisualSpec spec, byte[] png, int width, int height) {
        return result(spec, png, width, height, provenanceFor(spec), manifest());
    }

    private static VisualRenderResult result(VisualSpec spec, byte[] png, int width, int height,
                                             VisualProvenance provenance, Map<String, Object> manifest) {
        return new VisualRenderResult(png, "<svg xmlns=\"http://www.w3.org/2000/svg\"/>",
            provenance, width, height, manifest);
    }

    private static Function<String, Set<String>> lookup(Map<String, Set<String>> numbers) {
        return numbers::get;
    }

    @Test
    @DisplayName("合法规格 + 真实内容 PNG + 数值一致时通过")
    void passesValidRender() {
        VisualSpec spec = chartSpec("c1", "42", "claim-1");
        VisualRenderResult result = result(spec, validPng(1920, 1080), 1920, 1080);
        VisualGate.Result gate = VisualGate.check(spec, result,
            lookup(Map.of("claim-1", Set.of("42"))));
        assertTrue(gate.pass(), () -> "应通过：" + gate.findings());
        assertTrue(gate.findings().isEmpty());
    }

    @Test
    @DisplayName("数值解析支持千分位、尾部 %、容差 1e-9；非数字 value 不查数值")
    void numericParsingAndTolerance() {
        VisualSpec spec = new VisualSpec("comparison", "flat-editorial", "1:1", "数值解析", "",
            List.of(
                datum("k1", "千分位", "1,234", "", "r1"),
                datum("k2", "百分比", "12.5%", "", "r2"),
                datum("k3", "容差内", "1.0000000001", "", "r3")),
            7L);
        VisualRenderResult result = result(spec, validPng(1080, 1080), 1080, 1080);
        VisualGate.Result gate = VisualGate.check(spec, result, lookup(Map.of(
            "r1", Set.of("1234"),
            "r2", Set.of("12.5"),
            "r3", Set.of("1"))));
        assertTrue(gate.pass(), () -> "应通过：" + gate.findings());

        VisualSpec toleranceOut = chartSpec("k1", "1.00000001", "c1");
        VisualGate.Result failedTolerance = VisualGate.check(toleranceOut,
            result(toleranceOut, validPng(1920, 1080), 1920, 1080),
            lookup(Map.of("c1", Set.of("1"))));
        assertFalse(failedTolerance.pass());
        assertTrue(join(failedTolerance).contains("k1"));
        assertTrue(join(failedTolerance).contains("c1"));

        VisualSpec nonNumeric = chartSpec("k1", "较高", "c1");
        VisualGate.Result passNonNumeric = VisualGate.check(nonNumeric,
            result(nonNumeric, validPng(1920, 1080), 1920, 1080),
            lookup(Map.of("c1", Set.of())));
        assertTrue(passNonNumeric.pass(), () -> "非数字 value 不应查数值：" + passNonNumeric.findings());
    }

    @Test
    @DisplayName("concept_illustration：空 data 可通过，有 value 时需 ref 与数值一致")
    void conceptIllustrationBindingRules() {
        VisualSpec empty = new VisualSpec("concept_illustration", "warm-watercolor", "1:1", "概念", "",
            List.of(), 1L);
        assertTrue(VisualGate.check(empty, result(empty, validPng(1080, 1080), 1080, 1080), null).pass());

        VisualSpec emptyValue = new VisualSpec("concept_illustration", "warm-watercolor", "1:1", "概念", "",
            List.of(datum("k1", "标签", "", "", "")), 1L);
        assertTrue(VisualGate.check(emptyValue, result(emptyValue, validPng(1080, 1080), 1080, 1080), null).pass());

        VisualSpec numeric = new VisualSpec("concept_illustration", "warm-watercolor", "1:1", "概念", "",
            List.of(datum("k1", "标签", "42", "", "claim-1")), 1L);
        VisualGate.Result ok = VisualGate.check(numeric, result(numeric, validPng(1080, 1080), 1080, 1080),
            lookup(Map.of("claim-1", Set.of("42%"))));
        assertTrue(ok.pass(), () -> "concept 数值匹配应通过：" + ok.findings());

        VisualGate.Result mismatch = VisualGate.check(numeric, result(numeric, validPng(1080, 1080), 1080, 1080),
            lookup(Map.of("claim-1", Set.of("41"))));
        assertFalse(mismatch.pass());
        assertTrue(join(mismatch).contains("k1"));
        assertTrue(join(mismatch).contains("claim-1"));

        VisualSpec missingRef = new VisualSpec("concept_illustration", "warm-watercolor", "1:1", "概念", "",
            List.of(datum("k1", "标签", "42", "", "")), 1L);
        VisualGate.Result invalid = VisualGate.check(missingRef, null, null);
        assertFalse(invalid.pass());
        assertTrue(join(invalid).contains("k1"));
        assertTrue(join(invalid).contains("ref"));
    }

    @Test
    @DisplayName("规格畸形或结果为空时不抛异常，返回中文 findings")
    void invalidSpecAndNullResultFailGracefully() {
        VisualGate.Result nullSpec = VisualGate.check(null, null, null);
        assertFalse(nullSpec.pass());
        assertTrue(join(nullSpec).contains("视觉规格"));

        VisualSpec nonRenderable = new VisualSpec("scene_photo", "plain-sketch", "16:9", "标题", "",
            List.of(datum("k1", "标签", "1", "", "c1")), 0L);
        VisualGate.Result kindFail = VisualGate.check(nonRenderable, null, null);
        assertFalse(kindFail.pass());
        assertTrue(join(kindFail).contains("kind"));

        VisualSpec badAspect = new VisualSpec("chart", "plain-sketch", "21:9", "标题", "",
            List.of(datum("k1", "标签", "1", "", "c1")), 0L);
        VisualGate.Result aspectFail = VisualGate.check(badAspect, null, null);
        assertFalse(aspectFail.pass());
        assertTrue(join(aspectFail).contains("aspect"));

        VisualSpec missingRef = chartSpec("k1", "42", "");
        VisualGate.Result refFail = VisualGate.check(missingRef, null, null);
        assertFalse(refFail.pass());
        assertTrue(join(refFail).contains("k1"));
        assertTrue(join(refFail).contains("ref"));

        VisualSpec valid = chartSpec("c1", "42", "claim-1");
        VisualGate.Result nullResult = VisualGate.check(valid, null, ref -> Set.of("42"));
        assertFalse(nullResult.pass());
        assertTrue(join(nullResult).contains("渲染结果"));
    }

    @Test
    @DisplayName("PNG 为空、无法解码或格式非图像时拒收")
    void rejectsMissingOrUndecodablePng() {
        VisualSpec spec = chartSpec("c1", "42", "claim-1");
        VisualGate.Result nullPng = VisualGate.check(spec,
            result(spec, null, 1920, 1080), lookup(Map.of("claim-1", Set.of("42"))));
        assertFalse(nullPng.pass());
        assertTrue(join(nullPng).contains("PNG"));

        VisualGate.Result badBytes = VisualGate.check(spec,
            result(spec, new byte[] {1, 2, 3, 4}, 1920, 1080), lookup(Map.of("claim-1", Set.of("42"))));
        assertFalse(badBytes.pass());
        assertTrue(join(badBytes).contains("PNG"));
        assertTrue(join(badBytes).contains("解码"));
    }

    @Test
    @DisplayName("尺寸与结果记录或画幅期望不一致时拒收")
    void rejectsDimensionMismatch() {
        VisualSpec spec = chartSpec("c1", "42", "claim-1");
        VisualGate.Result actualVsRecord = VisualGate.check(spec,
            result(spec, validPng(1080, 1080), 1920, 1080), lookup(Map.of("claim-1", Set.of("42"))));
        assertFalse(actualVsRecord.pass());
        assertTrue(join(actualVsRecord).contains("渲染结果记录"));

        VisualSpec spec4x3 = new VisualSpec("chart", "plain-sketch", "4:3", "测试图表", "",
            List.of(datum("c1", "指标", "42", "", "claim-1")), 42L);
        VisualGate.Result aspectMismatch = VisualGate.check(spec4x3,
            result(spec4x3, validPng(1920, 1080), 1920, 1080), lookup(Map.of("claim-1", Set.of("42"))));
        assertFalse(aspectMismatch.pass());
        assertTrue(join(aspectMismatch).contains("画幅"));
        assertTrue(join(aspectMismatch).contains("1440x1080"));
    }

    @Test
    @DisplayName("溯源 provider/kind/theme 与规格不一致或被置空时拒收")
    void rejectsProvenanceMismatch() {
        VisualSpec spec = chartSpec("c1", "42", "claim-1");
        VisualProvenance wrong = new VisualProvenance("generate", "timeline", "t", "v", "flat-editorial",
            "hash", 1L, List.of());
        VisualGate.Result mismatch = VisualGate.check(spec,
            result(spec, validPng(1920, 1080), 1920, 1080, wrong, manifest()),
            lookup(Map.of("claim-1", Set.of("42"))));
        assertFalse(mismatch.pass());
        String text = join(mismatch);
        assertTrue(text.contains("provider"));
        assertTrue(text.contains("kind"));
        assertTrue(text.contains("theme"));

        VisualGate.Result nullProv = VisualGate.check(spec,
            result(spec, validPng(1920, 1080), 1920, 1080, null, manifest()),
            lookup(Map.of("claim-1", Set.of("42"))));
        assertFalse(nullProv.pass());
        assertTrue(join(nullProv).contains("溯源"));
    }

    @Test
    @DisplayName("manifest overflow/clipped 缺失或为 true 时拒收")
    void rejectsOverflowAndClipped() {
        VisualSpec spec = chartSpec("c1", "42", "claim-1");
        Map<String, Object> overflowManifest = manifest();
        overflowManifest.put("overflow", true);
        VisualGate.Result overflow = VisualGate.check(spec,
            result(spec, validPng(1920, 1080), 1920, 1080, provenanceFor(spec), overflowManifest),
            lookup(Map.of("claim-1", Set.of("42"))));
        assertFalse(overflow.pass());
        assertTrue(join(overflow).contains("overflow"));

        Map<String, Object> clippedManifest = manifest();
        clippedManifest.put("clipped", true);
        VisualGate.Result clipped = VisualGate.check(spec,
            result(spec, validPng(1920, 1080), 1920, 1080, provenanceFor(spec), clippedManifest),
            lookup(Map.of("claim-1", Set.of("42"))));
        assertFalse(clipped.pass());
        assertTrue(join(clipped).contains("clipped"));

        Map<String, Object> missing = manifest();
        missing.remove("overflow");
        missing.remove("clipped");
        VisualGate.Result missingKeys = VisualGate.check(spec,
            result(spec, validPng(1920, 1080), 1920, 1080, provenanceFor(spec), missing),
            lookup(Map.of("claim-1", Set.of("42"))));
        assertFalse(missingKeys.pass());
        assertTrue(join(missingKeys).contains("缺少 overflow"));
        assertTrue(join(missingKeys).contains("缺少 clipped"));

        Map<String, Object> stringFalse = manifest();
        stringFalse.put("overflow", "false");
        VisualGate.Result wrongType = VisualGate.check(spec,
            result(spec, validPng(1920, 1080), 1920, 1080, provenanceFor(spec), stringFalse),
            lookup(Map.of("claim-1", Set.of("42"))));
        assertFalse(wrongType.pass());
        assertTrue(join(wrongType).contains("overflow"));
    }

    @Test
    @DisplayName("空白、纯色与全透明 PNG 均拒收")
    void rejectsBlankAndSolidImages() {
        VisualSpec spec = chartSpec("c1", "42", "claim-1");
        Function<String, Set<String>> numbers = lookup(Map.of("claim-1", Set.of("42")));

        VisualGate.Result white = VisualGate.check(spec,
            result(spec, solidPng(1920, 1080, Color.WHITE, false), 1920, 1080), numbers);
        assertFalse(white.pass());
        assertTrue(join(white).contains("空白") || join(white).contains("纯色"));

        VisualGate.Result blue = VisualGate.check(spec,
            result(spec, solidPng(1920, 1080, new Color(0x1b6c80), false), 1920, 1080), numbers);
        assertFalse(blue.pass());
        assertTrue(join(blue).contains("纯色") || join(blue).contains("空白"));

        VisualGate.Result transparent = VisualGate.check(spec,
            result(spec, solidPng(1920, 1080, Color.WHITE, true), 1920, 1080), numbers);
        assertFalse(transparent.pass());
        assertTrue(join(transparent).contains("透明") || join(transparent).contains("空白"));
    }

    @Test
    @DisplayName("数据绑定：ref 缺失、查询为空/异常/不存在、数值不一致均带 key 与 ref 拒收")
    void rejectsBadDataBindings() {
        VisualSpec spec = chartSpec("k1", "42", "claim-x");
        VisualRenderResult result = result(spec, validPng(1920, 1080), 1920, 1080);

        VisualGate.Result noLookup = VisualGate.check(spec, result, null);
        assertFalse(noLookup.pass());
        assertTrue(join(noLookup).contains("numbersByRef"));
        assertTrue(join(noLookup).contains("k1"));
        assertTrue(join(noLookup).contains("claim-x"));

        VisualGate.Result missingRef = VisualGate.check(spec, result, ref -> null);
        assertFalse(missingRef.pass());
        assertTrue(join(missingRef).contains("引用不存在"));
        assertTrue(join(missingRef).contains("k1"));
        assertTrue(join(missingRef).contains("claim-x"));

        VisualGate.Result throwing = VisualGate.check(spec, result, ref -> {
            throw new IllegalStateException("ledger boom");
        });
        assertFalse(throwing.pass());
        assertTrue(join(throwing).contains("ledger boom"));
        assertTrue(join(throwing).contains("k1"));

        VisualGate.Result mismatch = VisualGate.check(spec, result, lookup(Map.of("claim-x", Set.of("41"))));
        assertFalse(mismatch.pass());
        assertTrue(join(mismatch).contains("不一致"));
        assertTrue(join(mismatch).contains("k1"));
        assertTrue(join(mismatch).contains("claim-x"));

        Map<String, Object> overflowManifest = manifest();
        overflowManifest.put("overflow", true);
        VisualGate.Result multiple = VisualGate.check(spec,
            result(spec, validPng(1920, 1080), 1920, 1080, provenanceFor(spec), overflowManifest),
            lookup(Map.of("claim-x", Set.of("41"))));
        assertFalse(multiple.pass());
        assertTrue(multiple.findings().size() >= 2, () -> "应同时报告多个问题：" + multiple.findings());
        assertTrue(join(multiple).contains("overflow"));
        assertTrue(join(multiple).contains("claim-x"));
    }

    private static String join(VisualGate.Result result) {
        assertNotNull(result);
        return String.join("\n", result.findings());
    }

    @Test
    @DisplayName("通过时 findings 必须为空且 pass 为 true")
    void passImpliesEmptyFindings() {
        VisualSpec spec = chartSpec("c1", "42", "claim-1");
        VisualGate.Result gate = VisualGate.check(spec,
            result(spec, validPng(1920, 1080), 1920, 1080), lookup(Map.of("claim-1", Set.of("42"))));
        assertEquals(gate.findings().isEmpty(), gate.pass());
    }
}
