package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/** 绑定 contentSha256 的独立审稿记录；内容变化后旧结论自动失效。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_review")
public class HeronArticleReview extends BaseEntity {
    @TableId
    private Long id;
    private Long versionId;
    private String reviewType;
    private String reviewerIdentity;
    private Boolean independent;
    private String decision;
    private String issuesJson;
    private String contentSha256;
}
