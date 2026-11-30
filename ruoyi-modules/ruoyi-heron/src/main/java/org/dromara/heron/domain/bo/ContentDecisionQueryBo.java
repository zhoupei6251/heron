package org.dromara.heron.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Map;

/**
 * 内容决策列表查询条件；分页参数由独立 PageQuery 传入。
 */
@Data
public class ContentDecisionQueryBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 按研究机会过滤，可空。 */
    private Long opportunityId;

    /** 决策类型，如 PRODUCE；精确匹配，可空。 */
    private String decisionType;

    /** 决策状态：proposed 待处理 / accepted 采纳 / rejected 否决；精确匹配，可空。 */
    private String status;

    /** 预留扩展条件，当前查询未使用。 */
    private Map<String, Object> params;
}
