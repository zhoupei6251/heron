package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 视觉模板与渲染开关；渲染器关闭时允许无图降级，不允许错图。 */
@Data
@ConfigurationProperties(prefix = "heron.article.visual")
public class ArticleVisualProperties {
    private boolean rendererEnabled;
    private String templateVersion = "article-visual-v2";
    private int coverWidth = 1200;
    private int coverHeight = 675;
    private int inlineWidth = 1080;
    private int inlineHeight = 720;
}
