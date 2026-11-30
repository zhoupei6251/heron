package org.dromara.heron.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Map;

/** 参考素材列表查询条件；分页参数由独立 PageQuery 传入。 */
@Data
public class ReferenceAssetQueryBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 平台标识，精确匹配。 */
    private String platform;
    /** 平台作品 ID，精确匹配。 */
    private String awemeId;
    /** 素材状态：DISCOVERED / CHECKING / RESTRICTED / PENDING_AUTH / ACQUIRING / ACQUIRED / FAILED。 */
    private String status;
    /** 许可状态：UNKNOWN / ALLOWED / RESTRICTED。 */
    private String licenseStatus;
    /** 预留扩展条件，当前查询未使用。 */
    private Map<String, Object> params;
}
