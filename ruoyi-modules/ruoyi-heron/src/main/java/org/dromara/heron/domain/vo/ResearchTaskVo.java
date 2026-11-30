package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronResearchTask;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 研究任务展示对象。
 */
@Data
@AutoMapper(target = HeronResearchTask.class)
public class ResearchTaskVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    /** 研究业务编号。 */
    private String researchNo;
    /** 触发研究的数据机会 id；不是从机会发起时为空。 */
    private Long opportunityId;
    /** 自然语言研究目标。 */
    private String goal;
    /** 分析等级：L1 / L2 / L3，决定执行器与预算倍数。 */
    private String grade;
    /** 任务状态：queued / running / succeeded / partial / failed / cancelling / cancelled。 */
    private String status;
    /** 模型给出的判断类型：PRODUCE / OBSERVE / REJECT / NEED_REVIEW。 */
    private String decisionType;
    /** 机会评分快照；当前链路未写入，评分只在创建时用于选档。 */
    private BigDecimal score;
    /** 模型对结论的置信度。 */
    private BigDecimal confidence;
    /** Agent 循环轮次。 */
    private Integer rounds;
    /** 工具调用次数。 */
    private Integer toolCalls;
    /** 输入 token 合计。 */
    private Long inputTokens;
    /** 输出 token 合计。 */
    private Long outputTokens;
    /** Agent 会话标识；同一研究重试时复用。 */
    private String sessionId;
    /** 第几次执行；重跑递增。 */
    private Integer attemptNo;
    private String resultText;
    /** 证据链 JSON：结论引用了哪些调用、哪些引用在账本里查不到。 */
    private String evidenceJson;
    /** 结构化研究报告：结论、要点、风险与快照绑定。 */
    private String reportJson;
    private String errorCode;
    private String errorReason;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
