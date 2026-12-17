package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronArticleClaimAudit;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 工作台可读的 Claim 审计元数据；不返回完整原文快照，避免正文二次扩散。 */
@Data
@AutoMapper(target = HeronArticleClaimAudit.class)
public class ArticleClaimAuditVo implements Serializable {
    private Long id;
    private Long workId;
    private Long versionId;
    private String schemaVersion;
    private String snapshotId;
    private String status;
    private String sourceUrl;
    private String sourceSha256;
    private String contentSha256;
    private String reportJson;
    private LocalDateTime createTime;
}
