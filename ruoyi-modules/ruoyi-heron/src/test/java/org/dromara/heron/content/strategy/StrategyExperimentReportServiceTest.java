package org.dromara.heron.content.strategy;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronContentStrategyExperiment;
import org.dromara.heron.domain.HeronStrategyObservation;
import org.dromara.heron.persistence.mapper.HeronContentStrategyExperimentMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 实验报告：未达样本阈值只出描述性字段，结构上不携带显著性/因果结论。 */
@DisplayName("实验描述性报告：小样本无显著性与因果字段")
class StrategyExperimentReportServiceTest {

    private final HeronContentStrategyExperimentMapper experimentMapper = mock(HeronContentStrategyExperimentMapper.class);
    private final StrategyObservationService observationService = mock(StrategyObservationService.class);

    private StrategyExperimentReportService service() {
        return new StrategyExperimentReportService(experimentMapper, observationService);
    }

    private static HeronContentStrategyExperiment experiment() {
        HeronContentStrategyExperiment row = new HeronContentStrategyExperiment();
        row.setId(700L);
        row.setLine("article");
        row.setVariableKey("hookType");
        row.setSampleThreshold(30);
        row.setObservationWindow("24h");
        row.setExperimentVersion(1);
        return row;
    }

    private static HeronStrategyObservation observation(String arm, int sampleSize) {
        HeronStrategyObservation row = new HeronStrategyObservation();
        row.setBucketValue(arm);
        row.setSampleSize(sampleSize);
        row.setMedian(20.0);
        row.setP25(15.0);
        row.setP75(25.0);
        row.setMissingRate(0.1);
        row.setConfidenceLevel(MetricDistribution.CONFIDENCE_LOW);
        row.setScope(MetricDistribution.SCOPE_OBSERVATION_ONLY);
        return row;
    }

    @Test
    @DisplayName("未达阈值：报告只含样本量/中位数/分位数/缺失率，不含显著性或因果字段")
    void belowThresholdReportIsDescriptiveOnly() {
        when(experimentMapper.selectById(700L)).thenReturn(experiment());
        when(observationService.list("article", "hookType"))
            .thenReturn(List.of(observation("CONTROL", 3), observation("TREATMENT", 3)));

        StrategyExperimentReportService.ExperimentReport report = service().report(700L);

        assertTrue(report.descriptiveOnly());
        assertEquals(2, report.arms().size());
        assertEquals(3, report.arms().get(0).sampleSize());
        assertEquals(20.0, report.arms().get(0).median());

        // 结构上不允许出现 p 值/显著性/提升幅度/效应量/因果结论类访问器。
        Set<String> declared = Arrays.stream(StrategyExperimentReportService.ExperimentReport.class.getRecordComponents())
            .map(c -> c.getName()).collect(Collectors.toSet());
        declared.addAll(Arrays.stream(StrategyExperimentReportService.ArmStat.class.getRecordComponents())
            .map(c -> c.getName()).collect(Collectors.toSet()));
        List<String> forbidden = declared.stream()
            .filter(name -> name.toLowerCase().matches(".*(pvalue|significan|lift|effectsize|causal|conclusion).*"))
            .toList();
        assertTrue(forbidden.isEmpty(), "报告不得携带显著性/因果字段: " + forbidden);
    }

    @Test
    @DisplayName("足量样本：descriptiveOnly=false，但仍不产出因果字段")
    void sufficientSampleStillHasNoCausalField() {
        when(experimentMapper.selectById(700L)).thenReturn(experiment());
        when(observationService.list("article", "hookType"))
            .thenReturn(List.of(observation("CONTROL", 30), observation("TREATMENT", 30)));

        StrategyExperimentReportService.ExperimentReport report = service().report(700L);

        assertFalse(report.descriptiveOnly());
        Set<String> declared = Arrays.stream(StrategyExperimentReportService.ExperimentReport.class.getRecordComponents())
            .map(c -> c.getName()).collect(Collectors.toSet());
        declared.addAll(Arrays.stream(StrategyExperimentReportService.ArmStat.class.getRecordComponents())
            .map(c -> c.getName()).collect(Collectors.toSet()));
        assertTrue(declared.stream().noneMatch(name ->
            name.toLowerCase().matches(".*(pvalue|significan|lift|effectsize|causal|conclusion).*")));
    }

    @Test
    @DisplayName("实验不存在：404 not_found")
    void unknownExperimentRejected() {
        when(experimentMapper.selectById(701L)).thenReturn(null);
        HeronBusinessException error = assertThrows(HeronBusinessException.class, () -> service().report(701L));
        assertEquals("content_strategy_experiment_not_found", error.getCode());
    }
}
