package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/** 冻结的选题快照；snapshotHash 覆盖完整有序输入。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_topic_snapshot")
public class HeronTopicSnapshot extends BaseEntity {
    @TableId
    private Long id;
    private String snapshotHash;
    private Long inputArtifactId;
    /** 完整有序输入 JSON；不依赖 heron_artifact，便于直接复算 hash。 */
    private String inputJson;
    private String strategyVersion;
    private Integer itemCount;
    private LocalDateTime createdAt;
}
