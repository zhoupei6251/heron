package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 图文质量门禁配置。
 *
 * <p>前缀固定到业务线与质量域，禁止用 {@code auto.enabled} 这类无法判断产线的键。
 */
@Data
@ConfigurationProperties(prefix = "heron.article.quality")
public class ArticleQualityProperties {

    /**
     * 默认独立审稿模型：Command Code 的 GLM-5.3-Flash。
     *
     * <p>它与作者模型 {@code deepseek/deepseek-v4.1-flash} 不同厂商，且比同价位
     * DeepSeek V4 Flash 更适合逐条 Claim 复核；部署侧仍可用配置覆盖。
     */
    public static final String DEFAULT_REVIEWER_MODEL = "z-ai/glm-5.3-flash";

    /** LEGACY 只记录；SHADOW 输出影子阻断；ENFORCE 缺独立审稿不得自动发布。 */
    private String publishGateMode = "SHADOW";

    /** 独立审稿模型；为空时不产生独立结论，ENFORCE 下只能 NEEDS_REVIEW。 */
    private String reviewerModel = DEFAULT_REVIEWER_MODEL;

    /** 单次语义复核最多送给模型的 Claim 数，防止长文撑爆上下文。 */
    private int maxSemanticClaims = 40;

    /** 语义复核提示词版本；变更时写入审稿账本，便于回溯。 */
    private String semanticPromptVersion = "semantic-claim-v1";

    public boolean enforce() {
        return "ENFORCE".equalsIgnoreCase(publishGateMode);
    }

    public boolean shadow() {
        return "SHADOW".equalsIgnoreCase(publishGateMode);
    }
}
