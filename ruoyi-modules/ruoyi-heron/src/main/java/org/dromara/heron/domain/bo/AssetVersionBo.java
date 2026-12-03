package org.dromara.heron.domain.bo;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/** 新增资产版本参数；版本不可变，重复修改应新增版本。 */
@Data
public class AssetVersionBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @NotNull(message = "资产 ID 不能为空")
    private Long assetId;

    private String prompt;

    @Size(max = 8000, message = "生成参数不能超过 8000 字")
    private String generationConfig;

    @Size(max = 8000, message = "清单不能超过 8000 字")
    private String manifestJson;

    private Long previewArtifactId;

    @Size(max = 64, message = "授权不能超过 64 字")
    private String license;

    @Size(max = 512, message = "来源不能超过 512 字")
    private String source;

    @Size(max = 255, message = "兼容性说明不能超过 255 字")
    private String compatibility;

    @Size(max = 64, message = "内容指纹不能超过 64 字")
    private String contentHash;
}
