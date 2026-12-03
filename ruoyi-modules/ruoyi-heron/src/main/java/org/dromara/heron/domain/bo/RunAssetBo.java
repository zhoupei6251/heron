package org.dromara.heron.domain.bo;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/** Run 绑定资产版本参数。 */
@Data
public class RunAssetBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @NotNull(message = "资产 ID 不能为空")
    private Long assetId;

    @NotNull(message = "资产版本 ID 不能为空")
    private Long assetVersionId;

    @Size(max = 48, message = "使用位置不能超过 48 字")
    private String usageRole;

    @Size(max = 160, message = "镜头引用不能超过 160 字")
    private String shotRef;

    /** AUTO / PREFERRED / PINNED；缺省 AUTO。 */
    @Size(max = 16, message = "选择模式不能超过 16 字")
    private String selectionMode;

    @Size(max = 8000, message = "覆盖快照不能超过 8000 字")
    private String overrideSnapshot;
}
