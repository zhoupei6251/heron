package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronUsageRecord;

import java.io.Serial;
import java.io.Serializable;

/**
 * 对外用量视图，未知 token 保持 null。
 */
@Data
@AutoMapper(target = HeronUsageRecord.class)
public class ProductionUsageVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 外部服务标识。 */
    private String provider;

    /** 模型标识。 */
    private String model;

    /** 调用状态：started / succeeded / failed / unknown。 */
    private String status;

    /** 输入 token；未知时为 null。 */
    private Long inputTokens;

    /** 输出 token；未知时为 null。 */
    private Long outputTokens;

    /** 调用耗时，毫秒。 */
    private Long elapsedMs;
}
