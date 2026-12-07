package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/**
 * 视频项目根对象：一条视频从选题到成片的长期业务身份。
 *
 * <p>项目只保存可编辑默认配置；每次生产由 Run 冻结自己的输入，改项目不动已运行 Run。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_video_project")
public class HeronVideoProject extends BaseEntity {

    @TableId private Long id;

    /** 项目归属用户，对象级权限按它判定。 */
    private Long ownerId;

    private String title;

    /** 选题与核心问题。 */
    private String topic;

    private String description;

    /** {@link org.dromara.heron.domain.enums.VideoProjectOrigin} 的取值。 */
    private String originType;

    /** 候选或研究来源引用；手工选题为空。 */
    private Long originRefId;

    /** 迁移期关联旧 {@code heron_news_work}；唯一但允许为空。 */
    private Long legacyWorkId;

    /** {@link org.dromara.heron.domain.enums.VideoProjectStatus} 的取值。 */
    private String status;

    /** 当前活动 Run（{@code heron_production_task.id}）；终结后清空。 */
    private Long activeRunId;

    private Long currentVersionId;

    /** 可编辑默认配置 JSON；不作为已运行 Run 的真实输入。 */
    private String projectConfig;

    /** 显式 CAS 乐观锁。 */
    @Version private Long revision;

    /** 冻结选题快照；手工项目为空。 */
    private Long topicSnapshotId;

    /** 选题决策；手工项目为空。 */
    private Long topicDecisionId;

    /** 消费的选题认领；手工项目为空。 */
    private Long topicReservationId;

    /** 决策归属账号别名；手工项目为空。 */
    private String accountId;

    /** 选题角度摘要；手工项目为空。 */
    private String angleHash;
}
