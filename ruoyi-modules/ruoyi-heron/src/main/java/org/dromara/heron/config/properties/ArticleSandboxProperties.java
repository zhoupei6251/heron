package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;
import java.util.Set;

/** 图文沙箱默认关闭；每个沙箱账号别名显式列出允许的候选来源 ID。 */
@Data
@ConfigurationProperties("heron.article.sandbox")
public class ArticleSandboxProperties {
    private boolean enabled;
    private Map<String, Set<Long>> accounts = Map.of();
}
