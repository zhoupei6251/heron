package org.dromara.heron.domain.bo;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 发布表现回填：平台侧数据由人工录入，或将来由开放平台接口拉取。
 *
 * @param versionId      被统计的视频版本
 * @param platform       平台标识，最长 32 位
 * @param plays          播放量，非负
 * @param completionRate 完播率，0-1 的小数
 * @param fiveSecondRetention 5 秒留存率，0-1 的小数；平台未给时为空
 * @param likes          点赞数，非负
 * @param comments       评论数，非负
 * @param shares         分享数，非负
 * @param fetchedAt      平台侧取数时间；为空时取入库时间
 * @param windowKey      采集窗口 24h/72h/7d；为空按 24h
 * @param sourceType     来源 API/EXPORT/MANUAL；为空按 MANUAL
 * @param rawRef         原始响应引用/摘要，不存大字段
 */
public record NewsMetricBo(@NotNull Long versionId,
                           @NotBlank @Size(max = 32) String platform,
                           @Min(0) Long plays,
                           @DecimalMin("0") @DecimalMax("1") BigDecimal completionRate,
                           @DecimalMin("0") @DecimalMax("1") BigDecimal fiveSecondRetention,
                           @Min(0) Long likes,
                           @Min(0) Long comments,
                           @Min(0) Long shares,
                           LocalDateTime fetchedAt,
                           String windowKey,
                           String sourceType,
                           String rawRef) implements Serializable {

    /** 兼容旧回填请求：没有 5 秒留存、窗口、来源与引用。 */
    public NewsMetricBo(Long versionId, String platform, Long plays, BigDecimal completionRate,
                        Long likes, Long comments, Long shares, LocalDateTime fetchedAt) {
        this(versionId, platform, plays, completionRate, null, likes, comments, shares, fetchedAt,
            null, null, null);
    }

    /** 兼容旧回填请求：带 5 秒留存，没有窗口、来源与引用。 */
    public NewsMetricBo(Long versionId, String platform, Long plays, BigDecimal completionRate,
                        BigDecimal fiveSecondRetention, Long likes, Long comments, Long shares,
                        LocalDateTime fetchedAt) {
        this(versionId, platform, plays, completionRate, fiveSecondRetention, likes, comments, shares,
            fetchedAt, null, null, null);
    }
}
