package org.dromara.heron.domain.vo;

import lombok.Data;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 发布表现采样展示对象：同一版本可以有多条采样，按 fetchedAt 取最新一条作为当前表现。
 *
 * <p>数据由人工回填或后续开放平台接口写入，是归因页与策略假设的唯一数字来源。
 */
@Data
public class NewsMetricVo implements Serializable {
    private Long id;
    /** 被采样的视频版本 id。 */
    private Long versionId;
    /** 平台标识。 */
    private String platform;
    /** 播放量。 */
    private Long plays;
    /** 完播率，取值 0~1。 */
    private BigDecimal completionRate;
    /** 5 秒留存率，取值 0~1；平台未给时为空。 */
    private BigDecimal fiveSecondRetention;
    /** 点赞数。 */
    private Long likes;
    /** 评论数。 */
    private Long comments;
    /** 分享数。 */
    private Long shares;
    /** 采样时间；同一版本取最新一条作为当前表现。 */
    private LocalDateTime fetchedAt;
    /** 采集窗口：24h / 72h / 7d；旧行为空。 */
    private String windowKey;
    /** 来源 API / EXPORT / MANUAL。 */
    private String sourceType;
    /** 原始响应引用/摘要，不存大字段。 */
    private String rawRef;
}
