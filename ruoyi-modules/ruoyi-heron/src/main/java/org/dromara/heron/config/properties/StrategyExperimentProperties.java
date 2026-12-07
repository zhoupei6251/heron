package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 内容策略实验(ContentStrategyExperiment)开关。
 *
 * <p>默认关闭：关闭时不产生分配、不读取实验变量，生产 Prompt 与旧行为完全一致；
 * 已落库的实验定义与分配读取不受此开关影响（审计/复盘场景）。
 */
@Data
@ConfigurationProperties(prefix = "heron.content.strategy-experiment")
public class StrategyExperimentProperties {

    /** 实验总开关；false 时不分配、不读实验变量。 */
    private boolean enabled = false;
}
