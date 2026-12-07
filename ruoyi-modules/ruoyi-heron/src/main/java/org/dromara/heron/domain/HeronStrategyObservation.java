package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/**
 * 策略观察(StrategyObservation)：确定性统计结果，可直接展示。
 *
 * <p>每个分组带样本量、中位数、P25/P75、缺失率与置信级别；小样本只标
 * {@code OBSERVATION_ONLY}，表里不设因果结论文本字段——观察不是规律。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_strategy_observation")
public class HeronStrategyObservation extends BaseEntity {

    @TableId
    private Long id;

    /** 业务线：article / news。 */
    private String line;

    /** 归因维度白名单键，如 accountId / routeKey / hookType / beatDensity / loopBack / coverVariant。 */
    private String dimension;

    /** 分组取值。 */
    private String bucketValue;

    /** 采集窗口：24h / 72h / 7d。 */
    private String windowKey;

    private Integer sampleSize;

    private Double median;

    private Double p25;

    private Double p75;

    /** 缺失率 0-1。 */
    private Double missingRate;

    /** NO_DATA / LOW / MEDIUM / HIGH。 */
    private String confidenceLevel;

    /** OBSERVATION_ONLY / DESCRIPTIVE。 */
    private String scope;

    /** 样本依据：版本/发布引用与口径摘要 JSON。 */
    private String basisJson;

    private LocalDateTime generatedAt;
}
