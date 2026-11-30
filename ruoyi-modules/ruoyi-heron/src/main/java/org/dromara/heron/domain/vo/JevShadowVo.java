package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronJevShadow;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * JEV SHADOW 对照记录展示对象：同一份候选概况，本地总编辑与外部判断器各选一次线的结果。
 *
 * <p>只用于阈值校准，不参与任何决策分支；失败、超时、预算耗尽记 undetermined，不等于「同意」。
 */
@Data
@AutoMapper(target = HeronJevShadow.class)
public class JevShadowVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    /** 候选概况标识，保证两次判断看的是同一份输入。 */
    private String poolId;
    /** 候选概况内容哈希。 */
    private String poolHash;
    /** 本地总编辑选择的线。 */
    private String localLine;
    /** 外部判断器选择的线。 */
    private String jevLine;
    /** 外部判断器的置信度。 */
    private Double jevConfidence;
    /** 两边是否选了同一条线；未决（undetermined）时为 null。 */
    private Boolean agree;
    /** 对照状态：ok / undetermined。 */
    private String status;
    /** 外部判断器模型标识。 */
    private String model;
    /** 外部判断器调用耗时，毫秒。 */
    private Long latencyMs;
    /** 未决原因码。 */
    private String errorCode;
    private LocalDateTime createTime;
}
