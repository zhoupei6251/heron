package org.dromara.heron.domain.bo;

import lombok.Data;
import org.dromara.heron.domain.enums.ProductionBizType;

import java.io.Serial;
import java.io.Serializable;
import java.util.Map;

/**
 * 任务中心查询条件，权限范围不由此对象覆盖；分页参数由独立 PageQuery 传入。
 */
@Data
public class ProductionQueryBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 生产线类型，可空。 */
    private ProductionBizType bizType;

    /** 任务状态：queued / running / cancelling / succeeded / failed / cancelled。 */
    private String status;

    /** 业务对象 ID，可空。 */
    private Long bizId;

    /** 预留扩展条件，当前查询未使用。 */
    private Map<String, Object> params;
}
