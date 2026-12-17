package org.dromara.heron.kernel.illustration;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.kernel.illustration.style.StyleCardRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("风格卡注册表：加载、校验与未知卡")
class StyleCardRegistryTest {

    @Test
    @DisplayName("默认扫描加载 plain-sketch，并读取 style.md 作为风格 DNA")
    void loadsPlainSketchCard() {
        StyleCardRegistry registry = new StyleCardRegistry();
        StyleCard card = registry.require("plain-sketch");

        assertEquals("plain-sketch", card.id());
        assertEquals("1", card.version());
        assertEquals("白底手绘示意", card.name());
        assertTrue(card.styleDna().contains("白底手绘线稿"));
        assertTrue(card.styleDna().contains("红、橙、蓝"));
        assertTrue(card.promptFragments().containsKey("default"));
        assertTrue(card.promptFragments().containsKey("flux"));
        assertEquals(0.50, card.thresholds().minWhiteRatio());
        assertEquals(0.998, card.thresholds().maxWhiteRatio());
        assertEquals(0.002, card.thresholds().minInkRatio());
        assertEquals(0.50, card.thresholds().maxInkRatio());
        assertEquals(0.08, card.thresholds().maxColorRatio());
        assertEquals(0.06, card.thresholds().maxTitleInkDensity());
        assertEquals(4, card.labels().maxLabels());
        assertEquals(6, card.labels().maxCharsPerLabel());
        assertTrue(registry.ids().contains("plain-sketch"));
        assertTrue(registry.all().stream().anyMatch(c -> "plain-sketch".equals(c.id())));
    }

    @Test
    @DisplayName("id 与目录名不一致启动失败")
    void rejectsIdDirectoryMismatch() {
        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new StyleCardRegistry("classpath*:style-fixtures/illustration/test-styles/bad-id/*/card.json"));
        assertTrue(error.getMessage().contains("目录不一致"), error.getMessage());
    }

    @Test
    @DisplayName("重复 id 启动失败")
    void rejectsDuplicateId() {
        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new StyleCardRegistry("classpath*:style-fixtures/illustration/test-styles/duplicate/*/*/card.json"));
        assertTrue(error.getMessage().contains("id 重复"), error.getMessage());
    }

    @Test
    @DisplayName("缺少阈值启动失败并明示字段")
    void rejectsMissingThresholds() {
        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new StyleCardRegistry("classpath*:style-fixtures/illustration/test-styles/missing-thresholds/*/card.json"));
        assertTrue(error.getMessage().contains("thresholds"), error.getMessage());
    }

    @Test
    @DisplayName("标注规则非法时校验失败")
    void rejectsInvalidLabelsFromList() {
        StyleCard card = new StyleCard("x", "1", "x", "dna",
            Map.of("default", "prompt"),
            new StyleCard.GateThresholds(0.45, 0.95, 0.05, 0.6, 0.08, 0.06),
            new StyleCard.LabelRules(0, 6));
        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> new StyleCardRegistry(List.of(card)));
        assertTrue(error.getMessage().contains("labels"), error.getMessage());
    }

    @Test
    @DisplayName("未登记的卡按 400 article_image_input 拒绝")
    void unknownCardIsBusinessInputError() {
        StyleCardRegistry registry = new StyleCardRegistry();
        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> registry.require("missing-card"));
        assertEquals(400, error.getStatus());
        assertEquals("article_image_input", error.getCode());
        assertTrue(error.getMessage().contains("未登记的插画风格卡：missing-card"));
    }
}
