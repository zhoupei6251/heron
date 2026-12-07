package org.dromara.heron.content.topic;

import java.time.LocalDateTime;

/** 外部来源进入 Topic Engine 的最小输入；正文是否抓取成功单独标记。 */
public record TopicCandidate(String title, String category, String sourceType, String sourceItemId,
                             String url, String publisher, Integer rankNo, LocalDateTime publishedAt,
                             String bodyStatus, Double heat, Long legacyCandidateId,
                             String metricKey, String unit) {

    /** 兼容旧采集器：没有旧候选 ID 和指标口径。 */
    public TopicCandidate(String title, String category, String sourceType, String sourceItemId,
                          String url, String publisher, Integer rankNo, LocalDateTime publishedAt,
                          String bodyStatus, Double heat) {
        this(title, category, sourceType, sourceItemId, url, publisher, rankNo, publishedAt,
            bodyStatus, heat, null, "heat", null);
    }
}
