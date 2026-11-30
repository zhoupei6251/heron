package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/** 参考视频素材：授权状态、下载租约与 OSS 指针；视频字节不落业务表。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_reference_asset")
public class HeronReferenceAsset extends BaseEntity {

    /** 授权状态：已发现，待校验。 */
    public static final String STATUS_DISCOVERED = "DISCOVERED";
    /** 授权状态：校验中（持租约）。 */
    public static final String STATUS_CHECKING = "CHECKING";
    /** 授权状态：受限，不得下载或入片。 */
    public static final String STATUS_RESTRICTED = "RESTRICTED";
    /** 授权状态：待人工授权。 */
    public static final String STATUS_PENDING_AUTH = "PENDING_AUTH";
    /** 授权状态：下载中（持租约）。 */
    public static final String STATUS_ACQUIRING = "ACQUIRING";
    /** 授权状态：已下载入库。 */
    public static final String STATUS_ACQUIRED = "ACQUIRED";
    /** 授权状态：失败，可重试。 */
    public static final String STATUS_FAILED = "FAILED";

    /** 许可状态：未知，默认不放行。 */
    public static final String LICENSE_UNKNOWN = "UNKNOWN";
    /** 许可状态：明确允许使用。 */
    public static final String LICENSE_ALLOWED = "ALLOWED";
    /** 许可状态：受限，禁止下载或入片。 */
    public static final String LICENSE_RESTRICTED = "RESTRICTED";

    @TableId private Long id;
    private Long trendId;
    private String platform;
    private String awemeId;
    private String status;
    private String licenseStatus;
    private String authorizationReason;
    private Long authorizedBy;
    private LocalDateTime authorizedAt;
    private String ossConfigKey;
    private String ossKey;
    private String ossUrl;
    private Long fileSize;
    private String contentSha256;
    private String mediaType;
    private LocalDateTime acquiredAt;
    private Integer attemptCount;
    private String runToken;
    private LocalDateTime leaseUntil;
    private Long reservedBytes;
    private String failureCode;
    private String failureReason;
}
