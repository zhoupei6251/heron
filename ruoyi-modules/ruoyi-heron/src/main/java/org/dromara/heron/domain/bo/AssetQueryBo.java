package org.dromara.heron.domain.bo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;

/** 资产列表查询条件。 */
@Data
public class AssetQueryBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String assetType;
    private String name;
    private String status;
    private Map<String, Object> params = new HashMap<>();
}
