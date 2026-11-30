package org.dromara.heron.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

/** 选择结果附带的 assets 闸结论；缺素材的文字回退也是通过，不是空帧。 */
@Data
public class MediaAssetGateVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 闸名，固定为 assets。 */
    private String gate;
    /** 闸输入定位，格式 scene:<sceneId>。 */
    private String inputLocator;
    /** 是否通过；当前构造路径恒为 true——缺素材退回文字也是通过，不是空帧。 */
    private boolean passed;
    /** 原因码与说明拼成的一句话。 */
    private String reason;
    /** 实测量：licenseChecked、fallbackToText、assetPresent，命中素材时还有 assetId。 */
    private Map<String, Object> measured;

    /**
     * 构造一次选材闸结论。
     *
     * @param inputLocator   闸输入定位，格式 scene:<sceneId>
     * @param reasonCode     结果码，如 selected 或退回纯文字的原因码
     * @param reason         结果说明
     * @param licenseChecked 是否查过素材许可
     * @param assetId        命中的素材 id；退回纯文字时为 null
     * @param fallbackToText 是否退回了纯文字
     */
    public MediaAssetGateVo(String inputLocator, String reasonCode, String reason,
                            boolean licenseChecked, Long assetId, boolean fallbackToText) {
        this.gate = "assets";
        this.inputLocator = inputLocator;
        this.passed = true;
        this.reason = reasonCode + " " + reason;
        this.measured = new LinkedHashMap<>();
        this.measured.put("licenseChecked", licenseChecked);
        this.measured.put("fallbackToText", fallbackToText);
        this.measured.put("assetPresent", assetId != null);
        if (assetId != null) {
            this.measured.put("assetId", Long.toString(assetId));
        }
    }
}
