package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/** 已确认的外部发布事实。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_publication")
public class HeronArticlePublication extends BaseEntity {
    @TableId
    private Long id;
    private Long projectId;
    private Long versionId;
    private String accountId;
    private String externalId;
    private String url;
    private LocalDateTime publishedAt;
    private Long rawReceiptArtifactId;
}
