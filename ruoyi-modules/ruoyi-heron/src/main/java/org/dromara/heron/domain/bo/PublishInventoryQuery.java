package org.dromara.heron.domain.bo;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.page.PageQuery;

import java.util.HashMap;
import java.util.Map;

/** 待发布池分页筛选；默认按优先分降序。 */
@Data
@EqualsAndHashCode(callSuper = true)
public class PublishInventoryQuery extends PageQuery {
    /** 评估状态：pending / eligible / hold / rejected / expired；缺省或空串都按 eligible 过滤。 */
    private String curationStatus;
    /** 发布状态：waiting / reserved / publishing / unknown / published / withdrawn / superseded；精确匹配。 */
    private String publishStatus;
    /** 产线标识，精确匹配。 */
    private String bizLine;
    /** 按作品过滤，可空。 */
    private Long workId;
    /** 预留扩展条件，当前查询未使用。 */
    private Map<String, Object> params = new HashMap<>();
}
