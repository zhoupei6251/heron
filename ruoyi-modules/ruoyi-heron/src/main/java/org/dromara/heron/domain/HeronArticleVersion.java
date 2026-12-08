package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/** 内容不可变的稿件版本；审稿只写审核字段。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_version")
public class HeronArticleVersion extends BaseEntity {

    @TableId
    private Long id;
    private Long workId;
    private Integer versionNo;
    /** 精确保留计算内容指纹时使用的 JSON 文本。 */
    private String contentSnapshot;
    private String contentSha256;
    /** 服务端冻结的作者身份：model:<实际请求模型> 或 user:<用户ID>。 */
    private String authorIdentity;
    /** pending / sandbox_approved / sandbox_rejected；不是发布准入状态。 */
    private String reviewStatus;
    private String reviewSha256;
    private Long reviewBy;
    private LocalDateTime reviewAt;
    private String reviewReason;
    /** V2 项目与派生关系；旧版本为 null。 */
    private Long projectId;
    /** 生成该版本的执行任务；用于冻结阶段重试幂等。 */
    private Long productionTaskId;
    private Long planArtifactId;
    private Long documentArtifactId;
    private Long previousVersionId;
    private String voiceProfileVersion;
    /** 创建本次版本前冻结的账号画像版本；旧版本为空。 */
    private String accountProfileVersion;
    /** 冻结的账号画像内容哈希；旧版本为空。 */
    private String accountProfileHash;
}
