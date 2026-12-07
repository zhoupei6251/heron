package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 共享 Topic Engine 配置；键名按业务线固定为 heron.topic。 */
@Data
@ConfigurationProperties(prefix = "heron.topic")
public class TopicEngineProperties {
    private String strategyVersion = "topic-v3";
    private int snapshotSize = 50;
    private int reservationMinutes = 120;
    /** 单次冻结的安全上限：候选先全部评分，再按分数展示；触顶会告警。 */
    private int maxSnapshotItems = 500;
}
