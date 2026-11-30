package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.io.Serial;

/** 视频画面素材：来源、显式许可、图像尺寸、内容指纹与 OSS 指针。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_media_asset")
public class MediaAsset extends BaseEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 当前只登记图片素材；视频素材走 {@link HeronReferenceAsset}。 */
    public static final String KIND_IMAGE = "IMAGE";
    /** del_flag 逻辑删除值。 */
    public static final String DELETED = "1";
    /** del_flag 存活值。 */
    public static final String ACTIVE = "0";

    @TableId private Long id;
    private String name;
    private String assetKind;
    private String sourceUri;
    /** 许可代码；能否使用由 {@link MediaAssetLicensePolicy} 判定。 */
    private String licenseCode;
    private String licenseEvidenceUri;
    /** 署名文本；CC_BY / CC_BY_SA 等需要署名的许可必须带。 */
    private String attribution;
    private String tags;
    private Integer width;
    private Integer height;
    private String orientation;
    private String contentSha256;
    private Long sizeBytes;
    private String mediaType;
    private String ossConfigKey;
    private String ossKey;
    private String ossUrl;
    @TableLogic private String delFlag;
}
