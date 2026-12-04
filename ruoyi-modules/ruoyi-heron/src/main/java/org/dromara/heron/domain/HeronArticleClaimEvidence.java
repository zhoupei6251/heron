package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Claim 到原文区间的多证据关系。 */
@Data
@TableName("heron_article_claim_evidence")
public class HeronArticleClaimEvidence {
    @TableId
    private Long id;
    private Long claimId;
    private Long segmentId;
    private String relation;
    private BigDecimal coverage;
    private String verifier;
    private BigDecimal confidence;
    private Integer startOffset;
    private Integer endOffset;
    private String quote;
    private LocalDateTime createTime;
}
