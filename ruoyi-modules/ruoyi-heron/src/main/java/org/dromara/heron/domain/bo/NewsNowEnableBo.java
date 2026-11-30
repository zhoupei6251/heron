package org.dromara.heron.domain.bo;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serializable;
import java.util.List;

/** 批量启用 NewsNow 平台。 */
@Data
public class NewsNowEnableBo implements Serializable {

    /** 待启用的 NewsNow 平台 ID，1-100 个；未知 ID 整批拒绝，已存在的跳过。 */
    @NotEmpty
    @Size(max = 100)
    private List<String> platformIds;
}
