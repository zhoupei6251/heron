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
    void doesNotSplitDecimalOrVersion() {
        assertFalse(NumericTokens.extract("版本 3.5.2 不是金额").contains("3.5."));
        assertTrue(NumericTokens.extract("版本 3.5.2").isEmpty());
    }

    @Test
    void detectsNumberEndingForBoundaryChecks() {
        assertTrue(NumericTokens.endsWithNumber("120"));
        assertFalse(NumericTokens.endsWithNumber("3.5%"));
        assertFalse(NumericTokens.endsWithNumber("3.5亿元"));
    }

    @Test
    void tokenQuoteMustRespectLeftAndRightBoundary() {
        assertEquals(1, NumericTokens.extract("共 12 个").size());
    }
}
