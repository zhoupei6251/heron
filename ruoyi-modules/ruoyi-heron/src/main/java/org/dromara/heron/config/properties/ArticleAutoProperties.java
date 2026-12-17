package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 头条图文自动线（{@code heron.news.auto}）：默认不产稿、不打开平台。 */
@Data
@ConfigurationProperties("heron.news.auto")
public class ArticleAutoProperties {
    private boolean enabled;
    private String cron = "-";
    private String account;
    private long ownerId;
    /**
     * 通用图源链（点缀）：场景、产品、生活类段落按这个顺序找图，前一个没候选再走下一个。
     * 写成逗号分隔的有序列表；每一项都必须是已登记的图源键。
     */
    private String imageProviders = "pixabay,commons,openverse";
    /**
     * 知识型图源链：历史、科学、人物、地图类段落与 {@code knowledge_explainer} 整篇默认走这条。
     * Commons 覆盖这类题材最全，因此排在第一位。
     */
    private String imageProvidersKnowledge = "commons,openverse,pixabay";
    /**
     * concept 段落 AI 插画总开关。默认开启；未配置模型凭据或生成失败时该段降级到检索链，
     * 不影响启动，也不改其他 image_role 的行为。
     */
    private boolean illustrationEnabled = true;
    /** 默认插画风格卡 id；{@code illustration_brief.style_card} 未指定时使用。 */
    private String illustrationStyleCard = "plain-sketch";
    /**
     * 插画模型链（逗号分隔）；链上模型未登记、未启用或调用失败都不阻断文章产出。
     *
     * <p>书写顺序不决定优先级：运行期按模型 JSON 的 {@code quality.score} 从高到低重排，
     * 这里只列「允许用哪几个」。</p>
     */
    private String illustrationModels = "modelscope@qwen-image-2.1-turbo,agnes@agnes-image-2.1-flash,cloudflare-workers-ai@flux-2-klein-4b,magpie@heron-image,zhipu@cogview-3-flash";
    /**
     * 默认生图链的质量准入门槛（0–100）：模型 JSON 的 {@code quality.score} 缺失或低于此值的模型
     * 不进默认候选链（仍保留注册表，供显式指定/对照实验调用）；{@code <= 0} 表示不按分数过滤。
     *
     * <p>初值 60 依据现有模型 quality.score 记录（zhipu 45 带官方水印、flux-1-schnell 55 画面偏简），
     * 待 P3 A/B/C 对照实验校准，见 {@code docs/plans/2026-12-17-p3-visual-route-comparison.md}。</p>
     */
    private int illustrationMinQualityScore = 60;
    /** 模型族缺省值；modelId 含 flux 时自动按 flux 选风格卡提示词片段。 */
    private String illustrationModelFamily = "default";
    /** 每个 concept 段生成的候选数（不同 seed）。 */
    private int illustrationCandidates = 2;
    /** 单张候选机检不过时的重试次数；每篇生成上限 = concept 段数 × 候选数 × (1 + 重试次数)。 */
    private int illustrationRetries = 1;
    /** 每日估算额度（按模型注册表 cost.amount 累计，单位 neurons）；超限该段转检索链。 */
    private double illustrationDailyNeurons = 10000.0;
    /** 显式准入来源 ID -> 原站正文选择器；新闻源本身也须处于启用且允许自动的状态。 */
    private Map<Long, String> sources = Map.of();
    /** 真实发布是第二道开关，并须逐源开通、通过灰度和确认平台许可。 */
    private boolean liveEnabled;
    private Set<Long> liveSources = Set.of();
    // 浏览器 profile 只从 heron.publish.toutiao.browser-profile-config 读取，自动线不再保留第二份路径。

    /** 运行输入使用的默认图源链：通用链。旧字段已由 {@link #imageProviders} 取代。 */
    public String imageProviderChain() {
        String general = Objects.toString(imageProviders, "").strip();
        return general.isEmpty() ? Objects.toString(imageProvidersKnowledge, "").strip() : general;
    }

    /** 运行输入使用的知识图源链；留空时回落通用链，避免配置清空后整条链消失。 */
    public String imageProviderKnowledgeChain() {
        String knowledge = Objects.toString(imageProvidersKnowledge, "").strip();
        return knowledge.isEmpty() ? imageProviderChain() : knowledge;
    }
}
