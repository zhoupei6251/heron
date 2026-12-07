package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/** 图文持续作品身份；版本、发布回执与指标都挂在项目下。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_project")
public class HeronArticleProject extends BaseEntity {
    @TableId
    private Long id;
    private String line;
    private Long topicId;
    private String accountId;
    private String angleHash;
    private String title;
    private String status;
    private Long latestVersionId;
    private Long legacyWorkId;
    private String projectConfig;
    private Long topicSnapshotId;
    private Long topicDecisionId;
    private Long topicReservationId;
    private Long revision;
}
