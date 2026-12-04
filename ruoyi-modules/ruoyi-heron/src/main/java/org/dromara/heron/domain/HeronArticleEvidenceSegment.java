package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 证据正文分段；start/end 指向归一化正文的绝对 offset。 */
@Data
@TableName("heron_article_evidence_segment")
public class HeronArticleEvidenceSegment {
    @TableId
    private Long id;
    private Long snapshotId;
    private String sourceId;
    private Integer segmentNo;
    private Integer startOffset;
    private Integer endOffset;
    private String segmentHash;
    private Long textArtifactId;
    private String segmentText;
    private LocalDateTime createTime;
}
