package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 共享 Topic Engine 配置；键名按业务线固定为 {@code heron.topic}。
 *
 * <p>快照扫描与分线配额键名显式对应产品线：{@code snapshot-article-limit} /
 * {@code snapshot-video-limit}，不使用 auto/news 这类模糊命名。
 */
@Data
@ConfigurationProperties(prefix = "heron.topic")
public class TopicEngineProperties {
    private String strategyVersion = "topic-v3";
    private int snapshotSize = 50;
    private int reservationMinutes = 120;
    /** 单次冻结的安全上限：候选先全部评分，再按分数展示；触顶会告警。 */
    private int maxSnapshotItems = 500;

    /** 快照扫描时间窗（小时）：只取事件时间（eventAt→publishedAt→firstSeenAt）落在最近 N 小时内的活跃主题。 */
    private int snapshotScanWindowHours = 168;

    /** 单次冻结允许扫描的候选上限；触顶时快照记录 truncated=true 并保留告警。 */
    private int snapshotScanLimit = 500;

    /** ARTICLE（图文）线快照配额：全量候选先评分，再按图文线分数独立截取。 */
    private int snapshotArticleLimit = 20;

    /** VIDEO（Vibe 视频）线快照配额：与图文线分别排序截取，不共享一个 Top N。 */
    private int snapshotVideoLimit = 10;
}
