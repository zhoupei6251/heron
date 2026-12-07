package org.dromara.heron.app.config;

import org.dromara.heron.config.properties.StrategyExperimentProperties;
import org.dromara.heron.config.properties.StrategySuggestionProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 策略反馈（观察 / 建议 / 实验）配置入口；每个前缀对应明确业务线。 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({StrategySuggestionProperties.class, StrategyExperimentProperties.class})
public class HeronStrategyConfiguration {
}
