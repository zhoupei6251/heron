package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 图文执行图与阶段缓存配置。
 *
 * <p>前缀固定到图文 业务线；新旧图通过版本号区分，不用布尔开关改写已创建的 Run。
 */
@Data
@ConfigurationProperties(prefix = "heron.article.pipeline")
public class ArticlePipelineProperties {

    /** 新 Run 使用的图版本：当前六阶段图（article-dag）或历史三节点图（article-legacy）。 */
    private String graphVersion = "article-dag";

    /** 是否复用已完成阶段的产物；关闭后仍按阶段顺序执行，但每次都重新落产物。 */
    private boolean stageCacheEnabled = true;

    /** 阶段缓存语义版本；阶段实现变化但提示词未变时递增，旧缓存随之失效。 */
    private String stageCacheSchemaVersion = "article-stage-cache";

    /** 单篇 Run 级模型调用上限，所有图文节点共享同一用量账本；<=0 表示不设上限。 */
    public static final int DEFAULT_MAX_MODEL_CALLS_PER_RUN = 12;
    private int maxModelCallsPerRun = DEFAULT_MAX_MODEL_CALLS_PER_RUN;
}
