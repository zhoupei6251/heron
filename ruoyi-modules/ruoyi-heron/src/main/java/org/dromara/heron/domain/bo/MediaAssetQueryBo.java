package org.dromara.heron.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;

/** 素材列表查询条件；分页参数由独立 PageQuery 传入。 */
@Data
public class MediaAssetQueryBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 素材名称，模糊匹配。 */
    private String name;
    /** 许可代码，精确匹配。 */
    private String licenseCode;
    /** 素材类型，当前仅 IMAGE。 */
    private String assetKind;
    /** 日期范围键：beginCreateTime / endCreateTime，按创建时间过滤。 */
    private Map<String, Object> params = new HashMap<>();
}
