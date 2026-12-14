package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/** 图文自动槽位和发布账本，一槽一次，与人工沙箱及视频发布隔离。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_auto_run")
public class HeronArticleAutoRun extends BaseEntity {
    @TableId
    private Long id;
    private LocalDateTime slotTime;
    private String account;
    private Long candidateId;
    private Long sourceId;
    private String evidenceUrl;
    private String evidenceHost;
    private String evidenceSha256;
    private Long workId;
    private Long versionId;
    /** 当前槽位对应的发布尝试；自动槽位只产稿，发布由 PublishDispatcher 统一发送。 */
    private Long publishAttemptId;
    /** 共享执行 Run；旧自动线该字段为空。 */
    private Long executionRunId;
    /** Topic 决策认领；旧自动线该字段为空。 */
    private Long topicReservationId;
    /** SHADOW 模式并行的 V3 执行 Run；正式产出仍走 LEGACY。 */
    private Long shadowExecutionRunId;
    /** LEGACY 与 SHADOW 的对比报告；只做观测，不参与发布准入。 */
    private String shadowReportJson;
    private String contentSha256;
    private String bundleSha256;
    /** 服务端生成的不可变 ZIP；不在查询视图返回。 */
    private byte[] archive;
    private String reviewQuote;
    private String status;
    private String publishSource;
    private String platformUrl;
    private String receiptJson;
    private String failureCode;
    private String failureReason;
}
