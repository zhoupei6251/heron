package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 策略建议(StrategySuggestion)：模型或规则提出的标题、Hook、结构或视觉建议。
 *
 * <p>入库即 {@code PENDING}；必须人工审批记录采纳人、原因与适用账号后才标记
 * {@code APPROVED}。未审批建议不得被任何生产路径消费；本实体不携带任何
 * Prompt / 配置改写动作。
 */
@Data
@TableName("heron_strategy_suggestion")
public class HeronStrategySuggestion implements Serializable {

    @TableId
    private Long id;

    private String schemaVersion;

    /** 业务线：article / news。 */
    private String line;

    /** HEADLINE / HOOK / STRUCTURE / VISUAL。 */
    private String suggestionType;

    /** 关联归因维度，可空。 */
    private String dimension;

    /** 关联分组取值，可空。 */
    private String bucketValue;

    /** 建议内容，一句话。 */
    private String claimText;

    /** 生成依据：观察引用与样本口径 JSON。 */
    private String basisJson;

    /** 模型/规则与提示词版本。 */
    private String source;

    /** 适用账号；空表示不区分账号。 */
    private String applicableAccountId;

    /** PENDING / APPROVED / REJECTED。 */
    private String status;

    /** 审批人。 */
    private Long decidedBy;

    private LocalDateTime decidedAt;

    /** 审批结论与原因。 */
    private String decideReason;

    private Long createdBy;

    private LocalDateTime createdAt;
}
