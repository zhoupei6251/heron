package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 主题原始信号观测；同一窗口允许多次采集，禁止覆盖历史。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_topic_signal")
public class HeronTopicSignal extends BaseEntity {
    @TableId
    private Long id;
    private Long topicId;
    private String signalType;
    private LocalDateTime observedAt;
    private BigDecimal rawValue;
    private BigDecimal normalizedValue;
    private String windowKey;
    private String version;
    private String metadataJson;
    /** 信号所属来源条目；来源级指标不能跨来源直接比较。 */
    private Long topicSourceId;
    /** 原始指标键，例如 heat/rank/reads。 */
    private String metricKey;
    /** 原始指标单位；缺单位不计算速度或加速度。 */
    private String unit;
}
