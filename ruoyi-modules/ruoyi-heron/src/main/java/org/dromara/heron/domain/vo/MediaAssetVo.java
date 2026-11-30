package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.MediaAsset;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 素材展示对象：来源、许可、尺寸、内容指纹与 OSS 指针。
 *
 * <p>许可不明的素材拒绝入库；选材时再按同一白名单复核一次。
 */
@Data
@AutoMapper(target = MediaAsset.class)
public class MediaAssetVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String name;
    /** 素材类型，当前仅 IMAGE。 */
    private String assetKind;
    private String sourceUri;
    /** 许可类型；许可不在生产白名单的素材拒绝入库。 */
    private String licenseCode;
    private String licenseEvidenceUri;
    /** 署名文本；CC_BY / CC_BY_SA 素材必填。 */
    private String attribution;
    /** 选材匹配用标签。 */
    private String tags;
    private Integer width;
    private Integer height;
    /** 方向，按上传图片宽高计算：PORTRAIT / LANDSCAPE / SQUARE。 */
    private String orientation;
    /** 内容 SHA-256，用于确认选中的具体文件没被替换。 */
    private String contentSha256;
    private Long sizeBytes;
    private String mediaType;
    private String ossConfigKey;
    private String ossKey;
    private String ossUrl;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
