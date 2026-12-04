package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 共享 Topic Engine 配置；键名按业务线固定为 heron.topic。 */
@Data
@ConfigurationProperties(prefix = "heron.topic")
public class TopicEngineProperties {
    private String strategyVersion = "topic-v2";
    private int snapshotSize = 50;
    private int reservationMinutes = 120;
    private int maxSnapshotItems = 200;
}
