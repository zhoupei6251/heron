package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/** 主题的一条来源条目；url、publisher 等来自外部，只作证据输入。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_topic_source")
public class HeronTopicSource extends BaseEntity {
    @TableId
    private Long id;
    private Long topicId;
    private String sourceItemId;
    private String sourceType;
    private String title;
    private String url;
    private String publisher;
    private Integer rankNo;
    private LocalDateTime publishedAt;
    private String bodyStatus;
    private Long rawArtifactId;
    /** 旧新闻候选 ID，只用于影子对账与回滚去重。 */
    private Long legacyCandidateId;
}
