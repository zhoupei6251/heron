package org.dromara.heron.content.strategy;

import org.dromara.heron.content.research.MetricInsightAnalyzer;

import java.util.List;
import java.util.Objects;

/**
 * 确定性分组统计：样本量、中位数、P25/P75、缺失率、置信级别与观察范围。
 *
 * <p>纯计算层，不碰库、不调模型。三条硬规矩：取不到的样本不猜；用中位数不用均值；
 * 样本不足只标观察，不产出因果结论字段。
 */
public final class MetricDistribution {

    public static final String CONFIDENCE_NO_DATA = "NO_DATA";
    public static final String CONFIDENCE_LOW = "LOW";
    public static final String CONFIDENCE_MEDIUM = "MEDIUM";
    public static final String CONFIDENCE_HIGH = "HIGH";

    public static final String SCOPE_OBSERVATION_ONLY = "OBSERVATION_ONLY";
    public static final String SCOPE_DESCRIPTIVE = "DESCRIPTIVE";

    /** 少于 30 条样本：置信级别 LOW，范围 OBSERVATION_ONLY，不得输出因果结论。 */
    public static final int LOW_SAMPLE_THRESHOLD = 30;
    /** 30–59 条 MEDIUM，60 条及以上 HIGH。 */
    public static final int MEDIUM_SAMPLE_THRESHOLD = 60;

    /**
     * 一组样本的统计结果。
     *
     * @param sampleSize   有效样本量（非空数值条数）
     * @param median       中位数；无样本为 null
     * @param p25          P25 分位数；无样本为 null
     * @param p75          P75 分位数；无样本为 null
     * @param missingRate  缺失率 0-1（总体为 0 记 1）
     * @param confidenceLevel NO_DATA / LOW / MEDIUM / HIGH
     * @param scope        OBSERVATION_ONLY / DESCRIPTIVE
     */
    public record Stat(long sampleSize, Double median, Double p25, Double p75, double missingRate,
                       String confidenceLevel, String scope) {
    }

    private MetricDistribution() {
    }

    /**
     * 汇总一组取值。
     *
     * @param values    有效取值；null 与非数值不计入样本量
     * @param population 该分组应有的样本总数（用于算缺失率）
     */
    public static Stat summarize(List<Double> values, long population) {
        List<Double> present = values == null ? List.of()
            : values.stream().filter(Objects::nonNull).toList();
        long n = present.size();
        double missingRate = population <= 0 ? 1.0
            : Math.min(1.0, Math.max(0.0, 1 - (double) n / population)) ;
        String confidence = n == 0 ? CONFIDENCE_NO_DATA
            : n < LOW_SAMPLE_THRESHOLD ? CONFIDENCE_LOW
            : n < MEDIUM_SAMPLE_THRESHOLD ? CONFIDENCE_MEDIUM : CONFIDENCE_HIGH;
        String scope = n < LOW_SAMPLE_THRESHOLD ? SCOPE_OBSERVATION_ONLY : SCOPE_DESCRIPTIVE;
        Double median = n == 0 ? null : round(MetricInsightAnalyzer.median(present));
        Double p25 = n == 0 ? null : round(MetricInsightAnalyzer.quantile(present, 0.25));
        Double p75 = n == 0 ? null : round(MetricInsightAnalyzer.quantile(present, 0.75));
        return new Stat(n, median, p25, p75, missingRate, confidence, scope);
    }

    private static Double round(double value) {
        return Double.isNaN(value) ? null : Math.round(value * 100d) / 100d;
    }
}
