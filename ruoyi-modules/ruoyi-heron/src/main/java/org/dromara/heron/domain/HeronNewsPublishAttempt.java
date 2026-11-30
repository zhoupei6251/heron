package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 与已发布事实分开记录不可回滚的外部尝试；候选级唯一活动尝试由数据库兜底。 */
@Data
@TableName("heron_news_publish_attempt")
public class HeronNewsPublishAttempt {
    @TableId private Long id;
    private Long candidateId;
    private Long workId;
    private Long versionId;
    private String videoSha;
    private String source;
    private String account;
    /** started / unknown / submitted / published / not_published；活动状态由生成列唯一键保证。 */
    private String status;
    private LocalDateTime startedAt;
    private LocalDateTime updatedAt;
    private Long actorId;
    /** 失败码；unknown 时记录为什么无法确认发布结果。 */
    private String failureCode;
    /** 人工核对后的结论人（published / not_published）。 */
    private Long resolvedBy;
    private LocalDateTime resolvedAt;
    private String resolutionReason;
}
