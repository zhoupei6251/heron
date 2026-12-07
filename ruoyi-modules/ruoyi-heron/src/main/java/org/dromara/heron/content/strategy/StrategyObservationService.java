package org.dromara.heron.content.strategy;

import cn.hutool.core.util.IdUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronStrategyObservation;
import org.dromara.heron.persistence.mapper.HeronStrategyObservationMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 策略观察(StrategyObservation)写读侧：确定性统计落账，可直接展示。
 *
 * <p>小样本只标 {@code OBSERVATION_ONLY}；本服务不产出因果结论字段，
 * 也不调用模型、不改 Prompt 或配置。
 */
@Service
@RequiredArgsConstructor
public class StrategyObservationService {

    public static final String LINE_ARTICLE = "article";
    public static final String LINE_NEWS = "news";
    private static final List<String> LINES = List.of(LINE_ARTICLE, LINE_NEWS);

    private final HeronStrategyObservationMapper observations;

    /** 读侧：按业务线与维度列观察记录，新的在前。 */
    public List<HeronStrategyObservation> list(String line, String dimension) {
        return observations.selectList(QueryBuilder.lambda(HeronStrategyObservation.class)
            .eq(line != null && !line.isBlank(), HeronStrategyObservation::getLine, line)
            .eq(dimension != null && !dimension.isBlank(), HeronStrategyObservation::getDimension, dimension)
            .orderByDesc(HeronStrategyObservation::getGeneratedAt).build());
    }

    /**
     * 记录（或覆盖）一个分组的确定性统计。
     *
     * @param line        article / news
     * @param dimension   归因维度白名单键
     * @param bucketValue 分组取值
     * @param windowKey   采集窗口 24h / 72h / 7d
     * @param values      分组有效取值
     * @param population  分组应有样本总数（算缺失率）
     * @param basisJson   样本依据摘要 JSON
     * @param actor       触发人
     */
    @Transactional(rollbackFor = Exception.class)
    public HeronStrategyObservation record(String line, String dimension, String bucketValue, String windowKey,
                                           List<Double> values, long population, String basisJson, Long actor) {
        String normalizedLine = line == null ? "" : line.strip();
        String normalizedDimension = dimension == null ? "" : dimension.strip();
        String normalizedBucket = bucketValue == null ? "" : bucketValue.strip();
        String normalizedWindow = windowKey == null ? "" : windowKey.strip();
        if (!LINES.contains(normalizedLine)) {
            throw new HeronBusinessException(400, "strategy_observation_invalid", "业务线必须是 article / news");
        }
        if (!StrategyDimensions.allowed(normalizedDimension)) {
            throw new HeronBusinessException(400, "strategy_observation_invalid",
                "维度不在白名单：" + dimension);
        }
        if (normalizedBucket.isEmpty()) {
            throw new HeronBusinessException(400, "strategy_observation_invalid", "分组取值不能为空");
        }
        if (!MetricCapturePlanner.isValidWindow(normalizedWindow)) {
            throw new HeronBusinessException(400, "strategy_observation_invalid", "采集窗口必须是 24h / 72h / 7d");
        }

        MetricDistribution.Stat stat = MetricDistribution.summarize(values, population);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        HeronStrategyObservation row = observations.selectOne(QueryBuilder.lambda(HeronStrategyObservation.class)
            .eq(HeronStrategyObservation::getLine, normalizedLine)
            .eq(HeronStrategyObservation::getDimension, normalizedDimension)
            .eq(HeronStrategyObservation::getBucketValue, normalizedBucket)
            .eq(HeronStrategyObservation::getWindowKey, normalizedWindow).build());
        boolean create = row == null;
        if (create) {
            row = new HeronStrategyObservation();
            row.setId(IdUtil.getSnowflakeNextId());
            row.setLine(normalizedLine);
            row.setDimension(normalizedDimension);
            row.setBucketValue(normalizedBucket);
            row.setWindowKey(normalizedWindow);
            row.setCreateTime(now);
            row.setCreateBy(actor);
        }
        row.setSampleSize((int) stat.sampleSize());
        row.setMedian(stat.median());
        row.setP25(stat.p25());
        row.setP75(stat.p75());
        row.setMissingRate(stat.missingRate());
        row.setConfidenceLevel(stat.confidenceLevel());
        row.setScope(stat.scope());
        row.setBasisJson(basisJson);
        row.setGeneratedAt(now);
        row.setUpdateTime(now);
        row.setUpdateBy(actor);
        if (create) {
            observations.insert(row);
        } else {
            observations.updateById(row);
        }
        return row;
    }
}
