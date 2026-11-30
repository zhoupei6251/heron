package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronContentDecision;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 内容决策展示对象。
 */
@Data
@AutoMapper(target = HeronContentDecision.class)
public class ContentDecisionVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    /** 产出这条判断的研究任务 id。 */
    private Long researchId;
    /** 研究所属执行序号；重跑递增，决策绑定产生它的那一次。 */
    private Integer attemptNo;
    /** 关联的数据机会 id；不是从机会发起时为空。 */
    private Long opportunityId;
    /** 判断类型：PRODUCE / OBSERVE / REJECT / NEED_REVIEW。 */
    private String decisionType;
    /** 模型自评置信度。 */
    private BigDecimal confidence;
    /** 模型给出的判断理由。 */
    private String decisionReason;
    /** 依据的快照标识；为空表示当时没有可绑定的快照。 */
    private String evidenceRef;
    /** 研究报告版本，用于复现当时的报告结构。 */
    private String reportVersion;
    /** 提示词版本。 */
    private String promptVersion;
    /** 生成该判断的模型标识。 */
    private String modelId;
    /** 人处理后的状态：proposed 待处理 / accepted 已采纳 / rejected 已否决。 */
    private String status;
    /** 做出采纳/否决的人；未处理时为空。 */
    private Long decidedBy;
    /** 处理时间；未处理时为空。 */
    private LocalDateTime decidedAt;
    /** 人的处理备注。 */
    private String decisionNote;
    /** 独立核验员的判定；未核验时为 null。 */
    private String verificationVerdict;
    private String verificationReason;
    /** 核验员指出的具体冲突，JSON 数组文本。 */
    private String verificationConflicts;
    /** 核验判 DISAGREE 时人工放行的理由；为空表示没有覆盖。 */
    private String verificationOverrideReason;
    /** 证据链不完整时人工放行的理由；为空表示没有覆盖。 */
    private String evidenceOverrideReason;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
