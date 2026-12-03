package org.dromara.heron.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;

/** 视频项目列表查询条件；分页参数由独立 PageQuery 传入。 */
@Data
public class VideoProjectQueryBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 标题，模糊匹配。 */
    private String title;
    /** 项目状态，精确匹配。 */
    private String status;
    /** 来源类型，精确匹配。 */
    private String originType;
    /** 日期范围键：beginCreateTime / endCreateTime，按创建时间过滤。 */
    private Map<String, Object> params = new HashMap<>();
}
