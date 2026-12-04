package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 快照内主题评分、路线与解释。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_topic_snapshot_item")
public class HeronTopicSnapshotItem extends BaseEntity {
    @TableId
    private Long id;
    private Long snapshotId;
    private Long topicId;
    private String featuresJson;
    private BigDecimal score;
    private String decision;
    private String angle;
    private String readerPromise;
    private String evidenceBudget;
    private BigDecimal visualPotential;
    private String riskFlags;
    private String scoreExplanation;
    private String rejectCode;
    private LocalDateTime createdAt;
}
