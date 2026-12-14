package org.dromara.heron.domain.bo;

import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.page.PageQuery;
import java.util.HashMap;
import java.util.Map;

/** 作品分页筛选；对象范围始终取会话。 */
@Data
@EqualsAndHashCode(callSuper = true)
public class VideoWorkQuery extends PageQuery {
    /** 作品标题，模糊匹配。 */
    private String title;
    /** 按来源候选过滤，可空。 */
    private Long candidateId;
    /** 日期范围键：beginUpdateTime / endUpdateTime，按更新时间过滤。 */
    private Map<String, Object> params = new HashMap<>();
}
