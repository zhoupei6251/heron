package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 图文 V3 执行图与阶段缓存配置。
 *
 * <p>前缀固定到图文 V3 业务线；新旧图通过版本号区分，不用布尔开关改写已创建的 Run。
 */
@Data
@ConfigurationProperties(prefix = "heron.article.v3")
public class ArticlePipelineProperties {

    /** 新 Run 使用的图版本：article-v3/2（六阶段）或 article-v3/1（三节点过渡图）。 */
    private String graphVersion = "article-v3/2";

    /** 是否复用已完成阶段的产物；关闭后仍按阶段顺序执行，但每次都重新落产物。 */
    private boolean stageCacheEnabled = true;

    /** 阶段缓存语义版本；阶段实现变化但提示词未变时递增，旧缓存随之失效。 */
    private String stageCacheSchemaVersion = "article-v3-stage-cache/2";
}
