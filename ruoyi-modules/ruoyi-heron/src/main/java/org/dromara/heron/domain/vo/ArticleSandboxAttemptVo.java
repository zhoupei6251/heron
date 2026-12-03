package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronArticleSandboxAttempt;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 沙箱尝试与回执，不代表已上任何外部平台。 */
@Data
@AutoMapper(target = HeronArticleSandboxAttempt.class)
public class ArticleSandboxAttemptVo implements Serializable {
    private Long id;
    private Long workId;
    private Long versionId;
    private Long bundleId;
    private String contentSha256;
    private String bundleSha256;
    private String account;
    private Long sourceId;
    private String slotKey;
    private String status;
    private String receiptJson;
    private String failureCode;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    private Long resolvedBy;
    private LocalDateTime resolvedAt;
    private String resolutionReason;

    /** 不从调用方接受发布来源。 */
    public String getPublishSource() { return "sandbox"; }
}
