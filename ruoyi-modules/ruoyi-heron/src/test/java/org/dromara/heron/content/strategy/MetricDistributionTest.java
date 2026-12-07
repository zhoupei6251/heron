package org.dromara.heron.content.strategy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 分组统计口径：样本量、中位数、分位数、缺失率、置信级别与观察范围。 */
@DisplayName("确定性分组统计")
class MetricDistributionTest {

    @Test
    @DisplayName("三组样本：中位数/P25/P75、缺失率、LOW 且只能观察")
    void smallSampleIsObservationOnly() {
        MetricDistribution.Stat stat = MetricDistribution.summarize(List.of(10.0, 20.0, 30.0), 3);

        assertEquals(3, stat.sampleSize());
        assertEquals(20.0, stat.median());
        assertEquals(15.0, stat.p25(), 0.001);
        assertEquals(25.0, stat.p75(), 0.001);
        assertEquals(0.0, stat.missingRate(), 0.0001);
        assertEquals(MetricDistribution.CONFIDENCE_LOW, stat.confidenceLevel());
        assertEquals(MetricDistribution.SCOPE_OBSERVATION_ONLY, stat.scope());
    }

    @Test
    @DisplayName("30 条及以上进入 DESCRIPTIVE；60 条及以上 HIGH")
    void sufficientSampleIsDescriptive() {
        List<Double> values = new ArrayList<>();
        for (int i = 1; i <= 30; i++) {
            values.add((double) i);
        }
        MetricDistribution.Stat medium = MetricDistribution.summarize(values, 30);
        assertEquals(30, medium.sampleSize());
        assertEquals(MetricDistribution.CONFIDENCE_MEDIUM, medium.confidenceLevel());
        assertEquals(MetricDistribution.SCOPE_DESCRIPTIVE, medium.scope());

        for (int i = 31; i <= 60; i++) {
            values.add((double) i);
        }
        MetricDistribution.Stat high = MetricDistribution.summarize(values, 60);
        assertEquals(MetricDistribution.CONFIDENCE_HIGH, high.confidenceLevel());
        assertEquals(MetricDistribution.SCOPE_DESCRIPTIVE, high.scope());
    }

    @Test
    @DisplayName("缺失率按总体计算；空样本 NO_DATA 且缺失率记 1")
    void missingRateAndNoData() {
        MetricDistribution.Stat partial = MetricDistribution.summarize(List.of(10.0, 20.0), 5);
        assertEquals(2, partial.sampleSize());
        assertEquals(0.6, partial.missingRate(), 0.0001);

        MetricDistribution.Stat empty = MetricDistribution.summarize(List.of(), 5);
        assertEquals(0, empty.sampleSize());
        assertEquals(1.0, empty.missingRate(), 0.0001);
        assertEquals(MetricDistribution.CONFIDENCE_NO_DATA, empty.confidenceLevel());
        assertEquals(MetricDistribution.SCOPE_OBSERVATION_ONLY, empty.scope());
        assertNull(empty.median());
        assertNull(empty.p25());
        assertNull(empty.p75());
    }

    @Test
    @DisplayName("null 取值不计入样本量")
    void nullValuesExcluded() {
        MetricDistribution.Stat stat = MetricDistribution.summarize(java.util.Arrays.asList(10.0, null, 30.0), 3);
        assertEquals(2, stat.sampleSize());
        assertEquals(0.3333, stat.missingRate(), 0.001);
    }

    @Test
    @DisplayName("统计结果不携带因果结论字段")
    void recordHasNoCausalClaimField() {
        MetricDistribution.Stat stat = MetricDistribution.summarize(List.of(1.0), 1);
        // 反射兜底：Stat 上不得出现 claim / causal / conclusion 之类字段
        for (var field : MetricDistribution.Stat.class.getRecordComponents()) {
            String name = field.getName().toLowerCase();
            assertTrue(!name.contains("claim") && !name.contains("causal") && !name.contains("conclusion"),
                "统计结果不得携带因果结论字段：" + field.getName());
        }
    }
}
