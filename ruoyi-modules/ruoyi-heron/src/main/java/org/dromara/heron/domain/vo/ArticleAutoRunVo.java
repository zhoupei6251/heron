package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronArticleAutoRun;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 槽位可审计结果，不附 ZIP、浏览器路径、凭据或原站正文。 */
@Data
@AutoMapper(target = HeronArticleAutoRun.class)
public class ArticleAutoRunVo implements Serializable {
    private Long id;
    private LocalDateTime slotTime;
    private String account;
    private Long candidateId;
    private Long sourceId;
    private String evidenceUrl;
    private String evidenceSha256;
    private Long workId;
    private Long versionId;
    private Long publishAttemptId;
    private Long shadowExecutionRunId;
    private String shadowReportJson;
    private String contentSha256;
    private String bundleSha256;
    private String status;
    private String publishSource;
    private String platformUrl;
    private String receiptJson;
    private String failureCode;
    private String failureReason;
    private LocalDateTime updateTime;
}
