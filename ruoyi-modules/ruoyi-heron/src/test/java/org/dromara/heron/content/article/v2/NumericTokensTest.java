package org.dromara.heron.content.article.v2;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 数字 token 边界：小数点、版本号和单位不能被拆成错误事实。 */
class NumericTokensTest {

    @Test
    void extractsAmountsAndPercentWithUnit() {
        assertTrue(NumericTokens.isNumeric("3.5%"));
        assertTrue(NumericTokens.extract("涨幅 3.5%，规模 120 亿元").contains("3.5%"));
    }

    @Test
    void doesNotSplitDecimalVersionOrRange() {
        assertEquals(java.util.Set.of("3.5.2"), NumericTokens.extract("版本 3.5.2"));
        assertFalse(NumericTokens.supports("版本 3.5.2", "3.5"));
        assertEquals(java.util.Set.of("6-9 小时"), NumericTokens.extract("预计 6-9 小时"));
    }

    @Test
    void doesNotConfuseDifferentUnitsOrSigns() {
        assertFalse(NumericTokens.supports("涨幅 3.5%", "3.5"));
        assertFalse(NumericTokens.supports("折合 3.5 亿元", "3.5 元"));
        assertFalse(NumericTokens.supports("同比 -3.5%", "3.5%"));
    }

    @Test
    void tokenQuoteMustRespectLeftAndRightBoundary() {
        assertEquals(1, NumericTokens.extract("共 12 个").size());
    }
}
