package org.dromara.heron.kernel.illustration;

import org.dromara.heron.kernel.illustration.style.StyleCardRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 风格卡库扩容回归：默认目录至少含手绘与四张新风格卡，且每张卡字段齐备。 */
class IllustrationStyleCardRegistryRegressionTest {

    private static final List<String> REQUIRED_IDS = List.of(
        "plain-sketch", "flat-editorial", "editorial-ink", "warm-watercolor", "isometric-diagram");

    @Test
    void defaultRegistryLoadsExpandedCatalogWithCompleteCards() {
        StyleCardRegistry registry = new StyleCardRegistry();

        assertTrue(registry.all().size() >= REQUIRED_IDS.size(), "风格卡库应至少含 " + REQUIRED_IDS.size() + " 张卡");
        for (String id : REQUIRED_IDS) {
            assertTrue(registry.ids().contains(id), "缺少风格卡：" + id);
            StyleCard card = registry.require(id);
            assertFalse(card.styleDna().isBlank(), id + " 缺少风格 DNA");
            assertTrue(card.promptFragments().containsKey("default"), id + " 缺少 default 提示词片段");
            assertTrue(card.thresholds().minWhiteRatio() > 0, id + " 白底率阈值无效");
            assertTrue(card.labels().maxLabels() > 0 && card.labels().maxCharsPerLabel() > 0, id + " 标注规则无效");
        }
    }
}
