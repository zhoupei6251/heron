package org.dromara.heron.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 场景选材结果。imageValue 选中时为 OSS 源地址，V2 落盘后替换为模板相对文件名；
 * TEXT_ONLY 时固定为空串，既有模板据此关闭图片区。
 */
@Data
public class MediaAssetSelectionVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private String sceneId;
    /** 场景序号，决定模板变量名 sceneN_image。 */
    private Integer sceneNumber;
    private String sceneType;
    /** 选材结果：SELECTED 选中素材，TEXT_ONLY 退回纯文字。 */
    private String status;
    /** 结果码，供上游解释为什么选中或为什么退回。 */
    private String reasonCode;
    private String reason;
    /** 模板变量名，固定为 scene{序号}_image。 */
    private String imageVariable;
    /** 选中时为素材地址，V2 落盘后替换为模板相对文件名；TEXT_ONLY 固定为空串。 */
    private String imageValue;
    /** 选中素材的 id；退回纯文字时为空。 */
    private Long assetId;
    private String assetName;
    /** 素材许可类型；不在生产白名单的素材不会被选中。 */
    private String licenseCode;
    private String licenseEvidenceUri;
    /** 署名文本；CC_BY / CC_BY_SA 素材必填。 */
    private String attribution;
    private String sourceUri;
    /** 素材内容 SHA-256，用于复现选中的具体文件。 */
    private String contentSha256;
    private Integer width;
    private Integer height;
    private String ossConfigKey;
    private String ossKey;
    /** assets 闸结论；无论选中还是退回纯文字都会给出。 */
    private MediaAssetGateVo gate;
}
