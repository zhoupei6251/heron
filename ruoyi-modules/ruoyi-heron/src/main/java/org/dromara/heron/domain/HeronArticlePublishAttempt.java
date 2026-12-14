package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/** 稳定 requestId 的发布尝试；UNKNOWN 只能对账或人工 Resolve。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_publish_attempt")
public class HeronArticlePublishAttempt extends BaseEntity {
    @TableId
    private Long id;
    private Long projectId;
    private Long versionId;
    private String requestId;
    private String accountAlias;
    /** MANUAL/AUTO；自动槽位只产稿入队，不再在 tick 内直接发布。 */
    private String channel;
    private String status;
    private String externalId;
    private Long receiptArtifactId;
    private String errorCode;
    private String payloadHash;
    /** 自动线冻结 ZIP 的 SHA；手动线等于 payloadHash。 */
    private String bundleSha256;
    private Integer attempts;
    private LocalDateTime nextAttemptAt;
    private Integer sessionGeneration;
    private String title;
    private LocalDateTime preparedAt;
    private LocalDateTime submittedAt;
    private LocalDateTime resolvedAt;
    private String resolveReason;
}
