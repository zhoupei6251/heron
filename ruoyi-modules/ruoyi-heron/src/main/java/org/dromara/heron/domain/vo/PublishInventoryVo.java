package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronPublishInventory;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 待发布池安全视图：不暴露工作目录与产物路径。 */
@Data
@AutoMapper(target = HeronPublishInventory.class)
public class PublishInventoryVo implements Serializable {
    private Long id;
    private Long versionId;
    private Long workId;
    private Long candidateId;
    /** 产出该成片时的执行队列（{@code task.biz_type}）；证据来源见版本冻结快照 kind。 */
    private String bizLine;
    private Long durationMs;
    /** 评估状态：pending 待评估 / eligible 合格 / hold 暂缓 / rejected 淘汰 / expired 过期。 */
    private String curationStatus;
    /**
     * 发布状态：waiting 待预占 / reserved 已预占 / publishing 发布中 / unknown 结果未知 /
     * published 已发布 / withdrawn 已下架 / superseded 已被新版本取代。
     */
    private String publishStatus;
    /** 评估总分；预占最低线按它过滤。 */
    private Integer priorityScore;
    /** 评分明细 JSON，各维 score 求和即总分。 */
    private String scoreBreakdown;
    /** 评估结论理由。 */
    private String curationReason;
    /** 评估器/提示词版本。 */
    private String curatorVersion;
    /** 评估时间。 */
    private LocalDateTime evaluatedAt;
    /** 合格条目的过期时间；过期后转 expired。 */
    private LocalDateTime expiresAt;
    /** 预占时间。 */
    private LocalDateTime reservedAt;
    /** 预留字段：原比例封面预览地址；设计上取自版本，当前列表查询未联表填充。 */
    private String coverUrl;
}
