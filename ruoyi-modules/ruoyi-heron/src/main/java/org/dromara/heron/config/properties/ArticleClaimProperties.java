package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 头条图文 Claim 的窗口参数。
 *
 * <p>配置前缀明确到渠道与契约，避免和 {@code heron.news.auto} 混在一起。
 * 这是当前唯一生产契约，不提供关闭开关；回滚靠版本化代码与发布侧 live 开关。
 */
@Data
@ConfigurationProperties(prefix = "heron.article.toutiao.claim")
public class ArticleClaimProperties {

    private int minBodyChars = 1800;
    private int maxBodyChars = 3000;
    private int minTitleChars = 18;
    private int maxTitleChars = 30;
    private int minSourceChars = 350;
    /** 只控制模型输入窗口；证据快照始终使用完整正文。 */
    private int maxModelSourceChars = 14000;
}
