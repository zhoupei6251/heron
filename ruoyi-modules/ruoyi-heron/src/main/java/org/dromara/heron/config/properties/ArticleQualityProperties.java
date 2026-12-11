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

    /**
     * 单批语义复核的 Claim 数；按批覆盖全文，不再用单次调用截断整篇。
     *
     * <p>0 或负数按 20 处理，避免配置误写导致所有 Claim 挤进一次请求。
     */
    private int semanticBatchSize = 20;

    /** 单批最大调用次数（含首次）；调用失败或模型输出违反契约时重试，耗尽后按 PARTIAL_REVIEW 收口。 */
    private int semanticBatchAttempts = 2;

    /**
     * 语义复核总上限；0 表示不设上限。
     *
     * <p>保留它只作为部署侧应急预算。超过上限时必须显式标记 coverage.truncated，
     * 且不能产出完整事实结论，禁止静默只审前 N 条。
     */
    private int maxSemanticClaims = 0;

    /** 语义复核提示词版本；变更时写入审稿账本，便于回溯。 */
    private String semanticPromptVersion = "semantic-claim-v3";

    public boolean enforce() {
        return "ENFORCE".equalsIgnoreCase(publishGateMode);
    }

    public boolean shadow() {
        return "SHADOW".equalsIgnoreCase(publishGateMode);
    }
}
