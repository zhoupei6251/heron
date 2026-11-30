package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/**
 * 单次外部调用账本，未知用量保持 null。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_usage_record")
public class HeronUsageRecord extends BaseEntity {

    @TableId(value = "id", type = IdType.INPUT)
    private Long id;

    private Long taskId;

    private Integer attemptNo;

    /** 调用幂等键；任务 + 尝试内唯一，重复登记视为重放。 */
    private String callId;

    /** 调用发生的生产阶段。 */
    private String stage;

    private String provider;

    private String model;

    /** 供应商侧调用 id，用于对账；供应商不回传时为空。 */
    private String providerCallId;

    /** started / succeeded / failed / unknown；未知用量字段保持 null。 */
    private String status;

    private Long inputTokens;

    private Long outputTokens;

    private Long elapsedMs;

    private String errorCode;
}
