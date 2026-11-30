package org.dromara.heron.domain.bo;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.page.PageQuery;
import java.util.HashMap;
import java.util.Map;

/** 来源列表筛选。 */
@Data
@EqualsAndHashCode(callSuper = true)
public class NewsSourceQuery extends PageQuery {
    /** 来源名称，模糊匹配。 */
    private String name;
    /** 抓取适配器类型，精确匹配。 */
    private String sourceType;
    /** 启停状态：0 启用，1 停用，精确匹配。 */
    private String enabled;
    /** 预留扩展条件，当前查询未使用。 */
    private Map<String, Object> params = new HashMap<>();
}
