package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronArticleVersion;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 稿件版本的冻结内容、指纹与沙箱审稿结果。 */
@Data
@AutoMapper(target = HeronArticleVersion.class)
public class ArticleVersionVo implements Serializable {
    private Long id;
    private Long workId;
    private Integer versionNo;
    /** 有生产任务的版本只能使用该任务冻结的 ZIP。 */
    private Long productionTaskId;
    /** 原样返回供审稿的 JSON 文本，版本列表不加载正文。 */
    private String contentSnapshot;
    private String contentSha256;
    private String authorIdentity;
    private String reviewStatus;
    private String reviewSha256;
    private Long reviewBy;
    private LocalDateTime reviewAt;
    private String reviewReason;
    private LocalDateTime createTime;
}
