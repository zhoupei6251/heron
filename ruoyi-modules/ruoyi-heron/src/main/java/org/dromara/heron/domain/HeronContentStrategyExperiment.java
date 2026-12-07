package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 内容策略实验(ContentStrategyExperiment)：版本化单变量对照。
 *
 * <p>状态机 {@code DRAFT → APPROVED → RUNNING → FROZEN / STOPPED}；只有人工批准
 * （记录批准人、原因）的实验才能进入 RUNNING。进入 RUNNING 后冻结变量键、取值、
 * 对照值与版本快照；已有发布回执的实验不得再改写变量或分配身份。
 *
 * <p>实验是否启用由全局开关 {@code heron.content.strategy-experiment.enabled} 控制，
 * 表内不存启用标记；实验变量只作用于被分配账号，不污染主策略默认值。
 */
@Data
@TableName("heron_content_strategy_experiment")
public class HeronContentStrategyExperiment implements Serializable {

    @TableId
    private Long id;

    /** 实验名称。 */
    private String name;

    /** 业务线：article / news。 */
    private String line;

    /** 约定变量键（单变量，白名单维度）。 */
    private String variableKey;

    /** 实验组取值。 */
    private String variableValue;

    /** 对照组沿用的已批准策略取值。 */
    private String controlValue;

    /** DRAFT / APPROVED / RUNNING / FROZEN / STOPPED。 */
    private String status;

    /** 实验版本快照；进入 RUNNING 后冻结。 */
    private Integer experimentVersion;

    /** 样本阈值；未达阈值只出描述性报告。 */
    private Integer sampleThreshold;

    /** 观察窗口：24h / 72h / 7d。 */
    private String observationWindow;

    /** 人工批准人。 */
    private Long approvedBy;

    private LocalDateTime approvedAt;

    /** 批准结论与原因。 */
    private String approveReason;

    private Long createdBy;

    private LocalDateTime createdAt;
}
