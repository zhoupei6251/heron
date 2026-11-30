package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 模型提出的策略假设。
 *
 * <p>每条都带可证伪条件与验证门槛；它不是结论，也不是预测，只回答「拿什么去验证」。
 */
@Data
@TableName("heron_strategy_hypothesis")
public class HeronStrategyHypothesis implements Serializable {

    @TableId
    private Long id;
    private String schemaVersion;
    /** 假设本身，一句话。 */
    private String claim;
    /** 分析维度，例如钩子类型、时长桶。 */
    private String dimension;
    /** 该维度下被检验的取值。 */
    private String bucketValue;
    /** 验证用指标。 */
    private String metric;
    /** 验证门槛：最少样本数与最少周数。 */
    private Integer minSamples;
    private Integer minWeeks;
    /** 可证伪条件：满足即推翻这条假设。 */
    private String falsifyIf;
    /** 生成依据。 */
    private String basis;
    private String source;
    private Long generatedBy;
    private LocalDateTime generatedAt;
}
