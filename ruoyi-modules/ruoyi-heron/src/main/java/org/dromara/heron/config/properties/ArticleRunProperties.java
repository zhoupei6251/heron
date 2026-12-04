package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Run 级预算；超限进入人工或放弃，不允许阶段各自无限重试。 */
@Data
@ConfigurationProperties(prefix = "heron.article.toutiao.run-budget")
public class ArticleRunProperties {
    private int maxModelCalls = 12;
    private int maxRepairRounds = 3;
    private int maxImageGenerations = 1;
    private int deadlineMinutes = 30;
}
