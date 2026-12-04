package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/** Run 内可恢复阶段；runId + stage + inputHash 唯一。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_task")
public class HeronArticleTask extends BaseEntity {
    @TableId
    private Long id;
    private Long runId;
    private Long projectId;
    private String stage;
    private String inputHash;
    private Integer attempt;
    private String status;
    private String leaseOwner;
    private LocalDateTime leaseUntil;
    private LocalDateTime heartbeatAt;
    private Long outputArtifactId;
    private String errorCode;
    private String errorReason;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
}
