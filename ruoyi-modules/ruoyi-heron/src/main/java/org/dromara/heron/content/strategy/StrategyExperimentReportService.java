package org.dromara.heron.content.strategy;

import lombok.RequiredArgsConstructor;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronContentStrategyExperiment;
import org.dromara.heron.domain.HeronStrategyObservation;
import org.dromara.heron.persistence.mapper.HeronContentStrategyExperimentMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 实验结果描述性报告：读取 PR9 落账的确定性统计，按对照/实验组汇总样本量、中位数、
 * 分位数与缺失率。
 *
 * <p>硬规矩：未达样本阈值只输出描述性字段；报告结构里不设显著性、p 值、提升幅度或
 * 因果结论字段——观察不是规律，小样本不得写成「显著提升」。
 */
@Service
@RequiredArgsConstructor
public class StrategyExperimentReportService {

    private static final List<String> ARMS = List.of(
        ContentStrategyExperimentService.ARM_CONTROL, ContentStrategyExperimentService.ARM_TREATMENT);

    private final HeronContentStrategyExperimentMapper experiments;
    private final StrategyObservationService observations;

    /**
     * 生成实验描述性报告。
     *
     * @throws HeronBusinessException 实验不存在（404 {@code content_strategy_experiment_not_found}）
     */
    public ExperimentReport report(long experimentId) {
        HeronContentStrategyExperiment experiment = experiments.selectById(experimentId);
        if (experiment == null) {
            throw new HeronBusinessException(404, "content_strategy_experiment_not_found", "实验不存在");
        }
        List<HeronStrategyObservation> rows = observations.list(experiment.getLine(), experiment.getVariableKey());
        List<ArmStat> arms = new ArrayList<>();
        for (String arm : ARMS) {
            HeronStrategyObservation row = rows.stream()
                .filter(item -> arm.equals(item.getBucketValue()))
                .findFirst().orElse(null);
            arms.add(row == null ? ArmStat.empty(arm) : ArmStat.from(row));
        }
        boolean descriptiveOnly = arms.stream()
            .anyMatch(stat -> stat.sampleSize() < experiment.getSampleThreshold());
        return new ExperimentReport(experiment.getId(), experiment.getExperimentVersion(), experiment.getLine(),
            experiment.getVariableKey(), experiment.getSampleThreshold(), experiment.getObservationWindow(),
            descriptiveOnly, List.copyOf(arms));
    }

    /** 单组描述性统计；只承载 PR9 确定性口径字段。 */
    public record ArmStat(String arm, int sampleSize, Double median, Double p25, Double p75,
                          double missingRate, String confidenceLevel, String scope) {

        static ArmStat empty(String arm) {
            return new ArmStat(arm, 0, null, null, null, 1.0,
                MetricDistribution.CONFIDENCE_NO_DATA, MetricDistribution.SCOPE_OBSERVATION_ONLY);
        }

        static ArmStat from(HeronStrategyObservation row) {
            return new ArmStat(row.getBucketValue(), row.getSampleSize() == null ? 0 : row.getSampleSize(),
                row.getMedian(), row.getP25(), row.getP75(),
                row.getMissingRate() == null ? 1.0 : row.getMissingRate(),
                row.getConfidenceLevel(), row.getScope());
        }
    }

    /**
     * 实验描述性报告。结构上不提供 p 值、显著性、提升幅度、效应量或因果结论访问器；
     * {@code descriptiveOnly=true} 时只允许展示描述性内容。
     */
    public record ExperimentReport(Long experimentId, Integer experimentVersion, String line, String variableKey,
                                   int sampleThreshold, String observationWindow, boolean descriptiveOnly,
                                   List<ArmStat> arms) {
    }
}
