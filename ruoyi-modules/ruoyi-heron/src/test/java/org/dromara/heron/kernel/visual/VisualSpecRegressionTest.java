package org.dromara.heron.kernel.visual;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.visual.VisualDatum;
import org.dromara.heron.domain.visual.VisualKind;
import org.dromara.heron.domain.visual.VisualProvenance;
import org.dromara.heron.domain.visual.VisualRenderResult;
import org.dromara.heron.domain.visual.VisualRoute;
import org.dromara.heron.domain.visual.VisualSpec;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("共享程序化绘图：视觉类型闭集、契约与规格校验")
class VisualSpecRegressionTest {

    private static VisualSpec chartSpec(VisualDatum... data) {
        return new VisualSpec("chart", "plain-sketch", "16:9", "测试标题", "副标题",
            List.of(data), 42L);
    }

    private static VisualDatum datum(String key, String label, String value, String unit, String ref) {
        return new VisualDatum(key, label, value, unit, ref);
    }

    private static HeronBusinessException assertInvalid(VisualSpec spec) {
        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> VisualSpecs.validate(spec));
        assertEquals(409, error.getStatus());
        assertEquals("visual_spec_invalid", error.getCode());
        assertFalse(error.getMessage() == null || error.getMessage().isBlank(), "失败原因必须可读");
        return error;
    }

    @Test
    @DisplayName("VisualKind 闭集包含 11 个编码，前 6 个程序化且可渲染，concept 仅可渲染")
    void visualKindClosedSet() {
        assertEquals(11, VisualKind.values().length);
        Set<String> codes = Set.of(
            "chart", "comparison", "process", "timeline", "diagram", "knowledge_card",
            "scene_photo", "history_photo", "science_photo", "concept_illustration", "atmosphere");
        for (VisualKind kind : VisualKind.values()) {
            assertTrue(codes.contains(kind.code()), "未预期编码：" + kind.code());
            assertEquals(Optional.of(kind), VisualKind.parse(kind.code()));
        }
        for (VisualKind kind : List.of(VisualKind.CHART, VisualKind.COMPARISON, VisualKind.PROCESS,
            VisualKind.TIMELINE, VisualKind.DIAGRAM, VisualKind.KNOWLEDGE_CARD)) {
            assertTrue(kind.programmatic(), kind + " 应为程序化类型");
            assertTrue(kind.renderable(), kind + " 应可渲染");
        }
        for (VisualKind kind : List.of(VisualKind.SCENE_PHOTO, VisualKind.HISTORY_PHOTO,
            VisualKind.SCIENCE_PHOTO, VisualKind.ATMOSPHERE)) {
            assertFalse(kind.programmatic(), kind + " 不应为程序化类型");
            assertFalse(kind.renderable(), kind + " 不应可渲染");
        }
        assertFalse(VisualKind.CONCEPT_ILLUSTRATION.programmatic());
        assertTrue(VisualKind.CONCEPT_ILLUSTRATION.renderable());

        assertTrue(VisualKind.parse(null).isEmpty());
        assertTrue(VisualKind.parse("").isEmpty());
        assertTrue(VisualKind.parse("unknown").isEmpty());
        assertTrue(VisualKind.parse("CHART").isEmpty());
    }

    @Test
    @DisplayName("VisualRoute 闭集与解析")
    void visualRouteClosedSet() {
        assertEquals("code", VisualRoute.CODE.code());
        assertEquals("generate", VisualRoute.GENERATE.code());
        assertEquals("search", VisualRoute.SEARCH.code());
        assertEquals(Optional.of(VisualRoute.CODE), VisualRoute.parse("code"));
        assertEquals(Optional.of(VisualRoute.GENERATE), VisualRoute.parse("generate"));
        assertEquals(Optional.of(VisualRoute.SEARCH), VisualRoute.parse("search"));
        assertTrue(VisualRoute.parse(null).isEmpty());
        assertTrue(VisualRoute.parse("").isEmpty());
        assertTrue(VisualRoute.parse("render").isEmpty());
    }

    @Test
    @DisplayName("Datum/Spec/Provenance/RenderResult 的 null 归一与防御拷贝")
    void recordsNormalizeAndCopy() {
        VisualDatum empty = new VisualDatum(null, null, null, null, null);
        assertEquals("", empty.key());
        assertEquals("", empty.label());
        assertEquals("", empty.value());
        assertEquals("", empty.unit());
        assertEquals("", empty.ref());

        List<VisualDatum> mutableData = new ArrayList<>();
        mutableData.add(datum("k1", "指标", "42", "%", "claim-1"));
        VisualSpec spec = new VisualSpec("chart", "plain-sketch", "16:9", "标题", null, mutableData, 7L);
        mutableData.add(datum("k2", "指标2", "1", "", "claim-2"));
        assertEquals("", spec.subtitle());
        assertEquals(1, spec.data().size(), "data 应做防御拷贝");
        assertThrows(UnsupportedOperationException.class,
            () -> spec.data().add(datum("k3", "x", "y", "", "z")));

        VisualSpec raw = new VisualSpec(null, null, null, null, null, null, 0L);
        assertNull(raw.kind());
        assertNull(raw.theme());
        assertNull(raw.aspect());
        assertNull(raw.title());
        assertEquals("", raw.subtitle());
        assertTrue(raw.data().isEmpty());

        assertEquals("programmatic", VisualProvenance.PROVIDER);
        assertEquals("programmatic", new VisualProvenance("programmatic", "chart", "t", "v", "theme",
            "hash", 1L, null).provider());
        List<String> refs = new ArrayList<>(List.of("claim-1"));
        VisualProvenance provenance = new VisualProvenance("programmatic", "chart", "t", "v", "theme",
            "hash", 1L, refs);
        refs.add("claim-2");
        assertEquals(List.of("claim-1"), provenance.refs());
        assertEquals(List.of(), new VisualProvenance("programmatic", "chart", "t", "v", "theme",
            "hash", 1L, null).refs());
        assertThrows(UnsupportedOperationException.class, () -> provenance.refs().add("x"));

        byte[] sourcePng = new byte[] {1, 2, 3};
        VisualRenderResult result = new VisualRenderResult(sourcePng, "<svg/>", provenance, 10, 20, null);
        sourcePng[0] = 9;
        assertArrayEquals(new byte[] {1, 2, 3}, result.png(), "构造后修改源数组不应影响结果");
        byte[] handedOut = result.png();
        handedOut[0] = 8;
        assertArrayEquals(new byte[] {1, 2, 3}, result.png(), "读取后修改返回数组不应影响结果");
        assertEquals(Map.of(), result.manifest());

        Map<String, Object> manifest = new HashMap<>();
        manifest.put("overflow", false);
        VisualRenderResult withManifest = new VisualRenderResult(null, null, provenance, 10, 20, manifest);
        manifest.put("clipped", true);
        assertEquals(1, withManifest.manifest().size(), "manifest 应做防御拷贝");
        assertThrows(UnsupportedOperationException.class, () -> withManifest.manifest().put("x", 1));
        assertNull(withManifest.png());
    }

    @Test
    @DisplayName("主题白名单固定 5 个 id")
    void themesWhitelist() {
        Set<String> expected = Set.of("plain-sketch", "flat-editorial", "editorial-ink",
            "warm-watercolor", "isometric-diagram");
        assertEquals(5, VisualThemes.ids().size());
        assertEquals(expected, VisualThemes.ids());
        for (String id : expected) {
            assertTrue(VisualThemes.supports(id));
        }
        assertFalse(VisualThemes.supports("unknown-theme"));
        assertFalse(VisualThemes.supports(""));
        assertFalse(VisualThemes.supports(null));
        assertThrows(UnsupportedOperationException.class, () -> VisualThemes.ids().add("other"));
    }

    @Test
    @DisplayName("合法规格：7 类可渲染 kind、边界长度与 refs 去重")
    void validSpecsAndRefs() {
        VisualDatum good = datum("k1", "指标", "42", "%", "claim-1");
        for (VisualKind kind : List.of(VisualKind.CHART, VisualKind.COMPARISON, VisualKind.PROCESS,
            VisualKind.TIMELINE, VisualKind.DIAGRAM, VisualKind.KNOWLEDGE_CARD)) {
            VisualSpec spec = new VisualSpec(kind.code(), "flat-editorial", "16:9", "标题", "", List.of(good), 1L);
            VisualSpecs.validate(spec);
        }
        VisualSpecs.validate(new VisualSpec("concept_illustration", "warm-watercolor", "9:16",
            "概念", "", List.of(), 0L));
        VisualSpecs.validate(new VisualSpec("concept_illustration", "warm-watercolor", "9:16",
            "概念", "", List.of(new VisualDatum("k1", "标签", "", "", "")), 0L));
        VisualSpecs.validate(new VisualSpec("concept_illustration", "warm-watercolor", "9:16",
            "概念", "", List.of(datum("k1", "标签", "42", "", "claim-1")), 0L));

        String title80 = "标".repeat(80);
        String subtitle160 = "副".repeat(160);
        VisualSpecs.validate(new VisualSpec("chart", "plain-sketch", "1:1", title80, subtitle160,
            List.of(good), 1L));

        List<VisualDatum> thirty = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            thirty.add(datum("k" + i, "标签" + i, "1", "", "ref-" + i));
        }
        VisualSpecs.validate(new VisualSpec("chart", "plain-sketch", "4:3", "三十项", "", thirty, 1L));

        List<VisualDatum> twelve = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            twelve.add(datum("k" + i, "标签" + i, "", "", ""));
        }
        VisualSpecs.validate(new VisualSpec("concept_illustration", "editorial-ink", "16:9",
            "十二项", "", twelve, 1L));

        List<VisualDatum> refsData = List.of(
            datum("k1", "l", "v", "u", "ref-a"),
            datum("k2", "l", "v", "u", ""),
            datum("k3", "l", "v", "u", "ref-b"),
            datum("k4", "l", "v", "u", "ref-a"),
            datum("k5", "l", "v", "u", "   "));
        VisualSpec refsSpec = new VisualSpec("chart", "plain-sketch", "16:9", "t", "", refsData, 0L);
        assertEquals(List.of("ref-a", "ref-b"), VisualSpecs.refs(refsSpec));
        assertEquals(List.of(), VisualSpecs.refs(null));

        assertArrayEquals(new int[] {1920, 1080}, VisualSpecs.expectedDimensions("16:9"));
        assertArrayEquals(new int[] {1440, 1080}, VisualSpecs.expectedDimensions("4:3"));
        assertArrayEquals(new int[] {1080, 1080}, VisualSpecs.expectedDimensions("1:1"));
        assertArrayEquals(new int[] {1080, 1920}, VisualSpecs.expectedDimensions("9:16"));
        assertThrows(IllegalArgumentException.class, () -> VisualSpecs.expectedDimensions("21:9"));
    }

    @Test
    @DisplayName("畸形规格：闭集、字段形状、长度与 ref 约束均抛 visual_spec_invalid")
    void invalidSpecsRejected() {
        VisualDatum good = datum("k1", "指标", "42", "%", "claim-1");
        assertInvalid(null);

        HeronBusinessException kindError = assertInvalid(
            new VisualSpec("unknown", "plain-sketch", "16:9", "t", "", List.of(good), 0L));
        assertTrue(kindError.getMessage().contains("kind"));
        assertInvalid(new VisualSpec("scene_photo", "plain-sketch", "16:9", "t", "", List.of(good), 0L));
        assertInvalid(new VisualSpec("atmosphere", "plain-sketch", "16:9", "t", "", List.of(good), 0L));
        assertInvalid(new VisualSpec("chart", "unknown-theme", "16:9", "t", "", List.of(good), 0L));
        assertInvalid(new VisualSpec("chart", "", "16:9", "t", "", List.of(good), 0L));
        assertInvalid(new VisualSpec("chart", null, "16:9", "t", "", List.of(good), 0L));
        assertInvalid(new VisualSpec("chart", "plain-sketch", "21:9", "t", "", List.of(good), 0L));
        assertInvalid(new VisualSpec("chart", "plain-sketch", null, "t", "", List.of(good), 0L));

        assertInvalid(new VisualSpec("chart", "plain-sketch", "16:9", null, "", List.of(good), 0L));
        assertInvalid(new VisualSpec("chart", "plain-sketch", "16:9", "   ", "", List.of(good), 0L));
        assertInvalid(new VisualSpec("chart", "plain-sketch", "16:9", "标".repeat(81), "", List.of(good), 0L));
        assertInvalid(new VisualSpec("chart", "plain-sketch", "16:9", "t", "副".repeat(161), List.of(good), 0L));

        assertInvalid(new VisualSpec("chart", "plain-sketch", "16:9", "t", "", List.of(), 0L));
        List<VisualDatum> thirtyOne = new ArrayList<>();
        for (int i = 0; i <= 30; i++) {
            thirtyOne.add(datum("k" + i, "标签", "1", "", "ref-" + i));
        }
        assertInvalid(new VisualSpec("chart", "plain-sketch", "16:9", "t", "", thirtyOne, 0L));
        List<VisualDatum> thirteen = new ArrayList<>();
        for (int i = 0; i < 13; i++) {
            thirteen.add(datum("k" + i, "标签", "", "", ""));
        }
        assertInvalid(new VisualSpec("concept_illustration", "plain-sketch", "16:9", "t", "", thirteen, 0L));

        List<VisualDatum> withNull = new ArrayList<>();
        withNull.add(null);
        assertInvalid(new VisualSpec("chart", "plain-sketch", "16:9", "t", "", withNull, 0L));

        assertInvalid(chartSpec(datum(" ", "标签", "1", "", "c1")));
        assertInvalid(chartSpec(datum("k".repeat(41), "标签", "1", "", "c1")));
        assertInvalid(chartSpec(datum("k1", " ", "1", "", "c1")));
        assertInvalid(chartSpec(datum("k1", "标".repeat(61), "1", "", "c1")));
        assertInvalid(chartSpec(datum("k1", "标签", "1".repeat(41), "", "c1")));
        assertInvalid(chartSpec(datum("k1", "标签", "1", "单".repeat(17), "c1")));

        HeronBusinessException missingRef = assertInvalid(chartSpec(datum("k1", "标签", "42", "", "")));
        assertTrue(missingRef.getMessage().contains("k1"));
        assertTrue(missingRef.getMessage().contains("ref"));

        assertInvalid(new VisualSpec("concept_illustration", "plain-sketch", "16:9", "t", "",
            List.of(new VisualDatum("k1", "标签", "42", "", "")), 0L));
        assertInvalid(new VisualSpec("concept_illustration", "plain-sketch", "16:9", "t", "",
            List.of(new VisualDatum("k1", "标签", "说明", "", "")), 0L));
    }
}
