package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/** 策略特征与表现的聚合统计；只提供解释，不直接改线上 Prompt。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_strategy_stat")
public class HeronArticleStrategyStat extends BaseEntity {
    @TableId
    private Long id;
    private String strategyVersion;
    private String featureKey;
    private String featureValue;
    private String windowKey;
    private Integer sampleSize;
    private String metricStats;
    private String confidenceJson;
    private LocalDateTime updatedAt;
}
