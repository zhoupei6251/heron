package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/** 一次冻结输入的执行；重跑创建新 Run，不覆盖旧阶段。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_run")
public class HeronArticleRun extends BaseEntity {
    @TableId
    private Long id;
    private Long projectId;
    private Integer runNo;
    private String triggerType;
    private String inputHash;
    private String status;
    private String budgetJson;
    private String strategyVersion;
    private String currentStage;
    private String errorCode;
    private String errorReason;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
}
