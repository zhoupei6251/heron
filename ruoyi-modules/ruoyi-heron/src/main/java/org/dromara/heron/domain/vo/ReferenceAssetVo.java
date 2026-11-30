package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronReferenceAsset;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/** 参考素材展示对象。 */
@Data
@AutoMapper(target = HeronReferenceAsset.class)
public class ReferenceAssetVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    /** 来源热点视频 id。 */
    private Long trendId;
    private String platform;
    /** 平台作品 id。 */
    private String awemeId;
    /**
     * 素材状态：DISCOVERED / CHECKING / RESTRICTED / PENDING_AUTH / ACQUIRING /
     * ACQUIRED / FAILED。
     */
    private String status;
    /** 许可状态：UNKNOWN / ALLOWED / RESTRICTED。 */
    private String licenseStatus;
    /** 人工授权或限制的理由；授权动作必填。 */
    private String authorizationReason;
    /** 授权操作人。 */
    private Long authorizedBy;
    /** 授权时间。 */
    private LocalDateTime authorizedAt;
    /** 下载后的存储配置 key。 */
    private String ossConfigKey;
    /** 下载后的存储对象 key。 */
    private String ossKey;
    /** 下载后的访问地址。 */
    private String ossUrl;
    /** 文件字节数。 */
    private Long fileSize;
    /** 文件内容 SHA-256。 */
    private String contentSha256;
    private String mediaType;
    /** 下载完成时间。 */
    private LocalDateTime acquiredAt;
    /** 下载尝试次数。 */
    private Integer attemptCount;
    /** 最近一次失败码。 */
    private String failureCode;
    /** 最近一次失败说明。 */
    private String failureReason;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
