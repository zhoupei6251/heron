package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/** 可追溯 Claim；一个 Claim 可关联多个原文 Segment。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_claim")
public class HeronArticleClaim extends BaseEntity {
    @TableId
    private Long id;
    private Long versionId;
    private String blockId;
    private String claimType;
    private String normalizedText;
    private String severity;
    private String status;
    private String verificationJson;
}
