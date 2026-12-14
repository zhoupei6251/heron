package org.dromara.heron.domain.vo;

import io.github.linpeilie.annotations.AutoMapper;
import lombok.Data;
import org.dromara.heron.domain.HeronNewsPublishAttempt;

import java.io.Serializable;
import java.time.LocalDateTime;

/** 仅在所属作品可读后返回，不暴露上传日志或文件路径。 */
@Data
@AutoMapper(target = HeronNewsPublishAttempt.class)
public class VideoPublishAttemptVo implements Serializable {
    private Long id;
    /** 本次尝试发布的视频版本 id。 */
    private Long versionId;
    /** 本次尝试绑定的成片 SHA-256。 */
    private String videoSha;
    /** 发布出口标识，如 sandbox / douyin-cli。 */
    private String source;
    /** 目标账号。 */
    private String account;
    /**
     * 尝试状态：started 已登记 / submitted 已提交 / published 平台已发布 /
     * unknown 结果未知 / not_published 人工确认未发布。
     */
    private String status;
    private LocalDateTime startedAt;
    private LocalDateTime updatedAt;
    /** 失败或结果未知的原因码。 */
    private String failureCode;
    /** 人工核对结论的操作人；未核对时为空。 */
    private Long resolvedBy;
    /** 人工核对时间；未核对时为空。 */
    private LocalDateTime resolvedAt;
    /** 人工核对结论的理由。 */
    private String resolutionReason;
}
