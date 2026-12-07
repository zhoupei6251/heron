package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.enums.ProductionStatus;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 任务中心视图，不包含令牌、快照和运行时细节。
 */
@Data
@AutoMapper(target = HeronProductionTask.class)
public class ProductionTaskVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;

    private ProductionBizType bizType;

    /** 执行队列，与 {@link #bizType} 同值；API 稳定期保留 bizType，新客户端可读本字段。 */
    private ProductionBizType workerQueue;

    /** 共享产线项目类型：VIDEO / ARTICLE；旧行为 null，前端按 VIDEO 兜底。 */
    private String projectType;

    /** 证据来源，取冻结快照 kind（article / data_board / trend / knowledge_explainer）；music_video 或无快照为 null。legacy 字段 bizType 语义是执行队列。 */
    private String evidenceSource;

    /** 业务对象 id；新闻视频线为作品 id。 */
    private Long bizId;

    /** 版本 id。 */
    private Long versionId;

    /** 任务状态：queued / running / cancelling / succeeded / failed / cancelled。 */
    private ProductionStatus status;

    /** 当前阶段名。 */
    private String stage;

    /** 进度 0~100；阶段开始时写 0~99，成功完成写 100。 */
    private Integer progress;

    /** 第几次执行；每次领取递增。 */
    private Integer attemptNo;

    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;

    private String errorCode;

    private String errorReason;

    /** 阶段轨迹，详情查询时拼装。新 DAG Run 用 runTasks；旧 Run 仍读 steps。 */
    private List<ProductionStepVo> steps;

    /** 新任务账：RunTask 列表；旧 Run 为空，前端应优先展示本字段。 */
    private List<RunTaskVo> runTasks;

    /** 外部调用用量，详情查询时拼装。 */
    private List<ProductionUsageVo> usage;

    /** 任务视图不返回产物，当前恒为空列表；成功产物在版本详情里。 */
    private List<ProductionFileVo> artifacts;
}
