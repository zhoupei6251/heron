package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/** 沙箱账本，独立于视频及真实平台发布状态。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_sandbox_attempt")
public class HeronArticleSandboxAttempt extends BaseEntity {
    @TableId
    private Long id;
    private Long workId;
    private Long versionId;
    private Long bundleId;
    private String contentSha256;
    private String bundleSha256;
    private String account;
    private Long sourceId;
    /** 调用方的演练槽位标识，作用域为目标账号。 */
    private String slotKey;
    /** started / unknown / sandbox_completed / not_submitted。 */
    private String status;
    /** 只存沙箱回执，不含真实平台作品链接。 */
    private String receiptJson;
    private String failureCode;
    private Long resolvedBy;
    private LocalDateTime resolvedAt;
    private String resolutionReason;
}
