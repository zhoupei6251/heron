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
