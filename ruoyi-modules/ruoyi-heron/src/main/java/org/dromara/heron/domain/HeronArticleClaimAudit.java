package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/**
 * 一次 Claim 编译的审计记录，和稿件版本一一对应。
 *
 * <p>快照、Claim 和门禁报告分开存：排查“为什么发”时不需要重新调用模型，
 * 也不能用发布回执反推内容事实。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_claim_audit")
public class HeronArticleClaimAudit extends BaseEntity {

    @TableId
    private Long id;
    private Long workId;
    private Long versionId;
    private String schemaVersion;
    private String snapshotId;
    /** PASS / FAIL，只表示确定性门禁，不代表人工审核。 */
    private String status;
    private String sourceUrl;
    private String sourceSha256;
    private String contentSha256;
    private String snapshotJson;
    private String claimsJson;
    private String reportJson;
}
