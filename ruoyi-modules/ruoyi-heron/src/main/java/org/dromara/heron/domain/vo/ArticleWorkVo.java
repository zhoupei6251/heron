package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronArticleWork;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 图文工作单详情。 */
@Data
@AutoMapper(target = HeronArticleWork.class)
public class ArticleWorkVo implements Serializable {
    private Long id;
    private Long candidateId;
    private Long ownerId;
    private String candidateTitle;
    /** 建单时的候选线索 JSON，不是新闻原文。 */
    private String evidenceSnapshot;
    private Long latestVersionId;
    private LocalDateTime updateTime;
}
