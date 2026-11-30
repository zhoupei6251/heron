package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/**
 * 发布库存池：所有视频线的成片出口。
 *
 * <p>评估状态（curation）与发布状态（publish）是两个维度：一条片子可以
 * 合格（eligible）而已发布（published），也可以被淘汰（rejected）但文件
 * 保留。淘汰只改状态，不删产物与历史。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_publish_inventory")
public class HeronPublishInventory extends BaseEntity {

    /** 待评估。 */
    public static final String CURATION_PENDING = "pending";
    /** 评估合格，可进入发布调度。 */
    public static final String CURATION_ELIGIBLE = "eligible";
    /** 人工暂缓：内容保留，不进入调度。 */
    public static final String CURATION_HOLD = "hold";
    /** 淘汰：只改状态，产物与历史不删除。 */
    public static final String CURATION_REJECTED = "rejected";
    /** 合格但过期未发布，由定时器自动转换。 */
    public static final String CURATION_EXPIRED = "expired";

    /** 等待调度。 */
    public static final String PUBLISH_WAITING = "waiting";
    /** 已被某次发布预占。 */
    public static final String PUBLISH_RESERVED = "reserved";
    /** 发布执行中。 */
    public static final String PUBLISH_PUBLISHING = "publishing";
    /** 发布结果未知，等人工核对；不能当失败直接重发。 */
    public static final String PUBLISH_UNKNOWN = "unknown";
    /** 已确认发布。 */
    public static final String PUBLISH_PUBLISHED = "published";
    /** 已撤回。 */
    public static final String PUBLISH_WITHDRAWN = "withdrawn";
    /** 同作品的其余条目已被更新发布替代。 */
    public static final String PUBLISH_SUPERSEDED = "superseded";

    @TableId private Long id;
    private Long versionId;
    private Long workId;
    private Long candidateId;
    private String bizLine;
    private Long durationMs;
    private String curationStatus;
    private String publishStatus;
    private Integer priorityScore;
    private String scoreBreakdown;
    private String curationReason;
    private String curatorVersion;
    private java.time.LocalDateTime evaluatedAt;
    private java.time.LocalDateTime expiresAt;
    private java.time.LocalDateTime reservedAt;
    private Long publishAttemptId;
}
