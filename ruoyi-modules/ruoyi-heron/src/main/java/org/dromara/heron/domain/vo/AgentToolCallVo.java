package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronAgentToolCall;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 研究期间一次工具调用的展示对象。
 *
 * <p>只含截断后的摘要，不返回工具原始返回：工具会碰到业务数据，全量留档等于复制一份数据出去。
 */
@Data
@AutoMapper(target = HeronAgentToolCall.class)
public class AgentToolCallVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    /** 所属研究 id。 */
    private Long researchId;
    /** 研究所属执行序号；重跑递增。 */
    private Integer attemptNo;
    /** Agent 循环轮次，从 1 起。 */
    private Integer roundNo;
    private String toolName;
    /** 截断后的入参摘要，非原文。 */
    private String requestSummary;
    /** 截断后的出参摘要，非原文。 */
    private String responseSummary;
    /** 调用状态：ok / failed。 */
    private String status;
    /** 调用耗时，毫秒。 */
    private Long durationMs;
    /** 失败码；成功时为空。 */
    private String errorCode;
    private LocalDateTime createTime;
}
