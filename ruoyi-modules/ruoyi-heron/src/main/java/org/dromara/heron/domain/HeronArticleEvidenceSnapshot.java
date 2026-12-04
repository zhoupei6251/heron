package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/** 不可变正文证据快照。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_evidence_snapshot")
public class HeronArticleEvidenceSnapshot extends BaseEntity {
    @TableId
    private Long id;
    private Long projectId;
    private Long versionId;
    private Integer sourceCount;
    private String normalizedHash;
    private Long artifactId;
    private String segmenterVersion;
    private String sourceUrl;
    private LocalDateTime createdAt;
}
