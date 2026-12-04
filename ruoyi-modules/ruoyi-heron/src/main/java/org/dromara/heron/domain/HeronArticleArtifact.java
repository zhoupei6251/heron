package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/** 图文产物索引；大对象本体不进入 MySQL。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_artifact")
public class HeronArticleArtifact extends BaseEntity {
    @TableId
    private Long id;
    private Long projectId;
    private Long runId;
    private Long taskId;
    private Long versionId;
    private String kind;
    private String bucket;
    private String objectKey;
    private String sha256;
    private Long bytes;
    private String contentType;
    private String metadataJson;
    private String status;
}
