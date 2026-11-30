package org.dromara.heron.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Map;

/**
 * 研究任务列表查询条件；分页参数由独立 PageQuery 传入。
 */
@Data
public class ResearchTaskQueryBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 按研究机会过滤，可空。 */
    private Long opportunityId;

    /** 任务状态：queued / running / succeeded / partial / failed / cancelling / cancelled。 */
    private String status;

    /** 决策类型，可空。 */
    private String decisionType;

    /** 预留：起止时间等扩展条件。 */
    private Map<String, Object> params;
}
