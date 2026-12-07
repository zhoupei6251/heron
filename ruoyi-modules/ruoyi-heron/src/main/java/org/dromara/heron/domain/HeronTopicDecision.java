package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/**
 * 按快照项、产品线、账号和角度冻结的选题决策。
 *
 * <p>决策一旦生成不改写；人工改判生成派生快照和新决策，保证旧生产可回溯。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_topic_decision")
public class HeronTopicDecision extends BaseEntity {

    @TableId private Long id;

    private Long snapshotId;

    private Long snapshotItemId;

    private Long topicId;

    /** ARTICLE / VIDEO。 */
    private String line;

    private String accountId;

    private String angle;

    private String angleHash;

    private java.math.BigDecimal score;

    /** ELIGIBLE / HOLD / REJECT。 */
    private String decision;

    private String readerPromise;

    private String riskFlags;

    private String reasonJson;
}
