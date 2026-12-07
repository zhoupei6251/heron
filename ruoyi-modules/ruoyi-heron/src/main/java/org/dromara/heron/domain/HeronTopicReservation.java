package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/** 唯一活动认领；activeKey 由数据库保证同主题同角度不并发重复生产。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_topic_reservation")
public class HeronTopicReservation extends BaseEntity {
    @TableId
    private Long id;
    private Long topicId;
    private Long snapshotId;
    private Long snapshotItemId;
    private Long decisionId;
    private String line;
    private String accountId;
    private String angleHash;
    private String status;
    private LocalDateTime expiresAt;
    private Long projectId;
}
