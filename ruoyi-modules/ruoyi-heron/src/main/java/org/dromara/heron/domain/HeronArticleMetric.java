package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

import java.time.LocalDateTime;

/** 按采集时间分窗保存的发布表现。 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_article_metric")
public class HeronArticleMetric extends BaseEntity {
    @TableId
    private Long id;
    private Long publicationId;
    private LocalDateTime capturedAt;
    private String windowKey;
    private String metricJson;
    private Long rawReceiptArtifactId;
    private String sourceType;
    /** 幂等键：article:{publicationId}:{window}:{时点桶}:{source}。 */
    private String idempotencyKey;
    /** 原始响应引用/摘要（artifact 标识或 payload 引用），不存大字段。 */
    private String rawRef;
}
