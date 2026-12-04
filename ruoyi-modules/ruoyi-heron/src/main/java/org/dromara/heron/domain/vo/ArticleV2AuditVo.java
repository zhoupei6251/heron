package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronArticleV2Audit;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 工作台可读的 V2 审计元数据；不返回完整原文快照，避免正文二次扩散。 */
@Data
@AutoMapper(target = HeronArticleV2Audit.class)
public class ArticleV2AuditVo implements Serializable {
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
