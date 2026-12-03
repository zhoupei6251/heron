package org.dromara.heron.domain.bo;

import io.github.linpeilie.annotations.AutoMapper;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;
import org.dromara.heron.domain.HeronAsset;

import java.io.Serial;
import java.io.Serializable;

/** 资产主档新建/编辑参数。 */
@Data
@AutoMapper(target = HeronAsset.class, reverseConvertGenerate = false)
public class AssetBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;

    @NotBlank(message = "资产类型不能为空", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 16, message = "资产类型不能超过 16 字", groups = {AddGroup.class, EditGroup.class})
    private String assetType;

    @NotBlank(message = "资产编码不能为空", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 64, message = "资产编码不能超过 64 字", groups = {AddGroup.class, EditGroup.class})
    private String code;

    @NotBlank(message = "资产名称不能为空", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 100, message = "资产名称不能超过 100 字", groups = {AddGroup.class, EditGroup.class})
    private String name;

    @Size(max = 1000, message = "资产描述不能超过 1000 字", groups = {AddGroup.class, EditGroup.class})
    private String description;

    @Size(max = 500, message = "标签不能超过 500 字", groups = {AddGroup.class, EditGroup.class})
    private String tags;

    private Long coverArtifactId;
}
