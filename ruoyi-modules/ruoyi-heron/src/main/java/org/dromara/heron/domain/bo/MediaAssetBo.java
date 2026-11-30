package org.dromara.heron.domain.bo;

import io.github.linpeilie.annotations.AutoMapper;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;
import org.dromara.heron.domain.MediaAsset;

import java.io.Serial;
import java.io.Serializable;

/** 素材新增/编辑的可编辑元数据；类型、尺寸、指纹与 OSS 指针只由服务端写入。 */
@Data
@AutoMapper(target = MediaAsset.class, reverseConvertGenerate = false)
public class MediaAssetBo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 编辑时必填；新增由服务端生成。 */
    private Long id;

    @NotBlank(message = "素材名称不能为空", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 100, message = "素材名称不能超过 100 字", groups = {AddGroup.class, EditGroup.class})
    private String name;

    /** 素材来源页或原始地址，必须是完整的 http/https 地址。 */
    @NotBlank(message = "素材来源不能为空", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 2048, message = "素材来源不能超过 2048 字", groups = {AddGroup.class, EditGroup.class})
    private String sourceUri;

    /** 许可代码，必须命中生产白名单（OWNED / PUBLIC_DOMAIN / CC0 / CC_BY / CC_BY_SA），服务端统一转大写。 */
    @NotBlank(message = "素材许可不能为空", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 32, message = "素材许可代码不能超过 32 字", groups = {AddGroup.class, EditGroup.class})
    private String licenseCode;

    /** 许可证明地址，必须是完整的 http/https 地址。 */
    @NotBlank(message = "许可证明不能为空", groups = {AddGroup.class, EditGroup.class})
    @Size(max = 2048, message = "许可证明不能超过 2048 字", groups = {AddGroup.class, EditGroup.class})
    private String licenseEvidenceUri;

    /** 署名文本；CC_BY / CC_BY_SA 素材必填。 */
    @Size(max = 1000, message = "署名不能超过 1000 字", groups = {AddGroup.class, EditGroup.class})
    private String attribution;

    /** 场景标签，逗号分隔；选材时按关键词逐个做包含匹配。 */
    @Size(max = 500, message = "场景标签不能超过 500 字", groups = {AddGroup.class, EditGroup.class})
    private String tags;
}
