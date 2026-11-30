package org.dromara.heron.domain.bo;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.page.PageQuery;
import java.util.HashMap;
import java.util.Map;

/** 候选筛选；团队输入不接受 owner 覆盖参数。 */
@Data
@EqualsAndHashCode(callSuper = true)
public class NewsCandidateQuery extends PageQuery {
    /** 标题，模糊匹配。 */
    private String title;
    /** 是否已认领：true 只看已认领，false 只看未认领，null 不限。 */
    private Boolean claimed;
    /** 日期范围键：beginLastSeenAt / endLastSeenAt，按最近出现时间过滤。 */
    private Map<String, Object> params = new HashMap<>();
}
