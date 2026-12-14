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
    private String imageProvider = "pixabay";
    /** 主图源无候选或瞬时上游失败时按 query 回退的图源；空表示不兜底。 */
    private String imageProviderFallback = "openverse";
    /** 显式准入来源 ID -> 原站正文选择器；新闻源本身也须处于启用且允许自动的状态。 */
    private Map<Long, String> sources = Map.of();
    /** 真实发布是第二道开关，并须逐源开通、通过灰度和确认平台许可。 */
    private boolean liveEnabled;
    private Set<Long> liveSources = Set.of();
    // 浏览器 profile 只从 heron.publish.toutiao.browser-profile-config 读取，自动线不再保留第二份路径。

    /** 运行输入使用的图源链：主源[,兜底]；兜底为空或与主源相同的单值链。 */
    public String imageProviderChain() {
        String primary = Objects.toString(imageProvider, "").strip();
        String fallback = Objects.toString(imageProviderFallback, "").strip();
        if (primary.isEmpty()) return fallback;
        if (fallback.isEmpty() || fallback.equalsIgnoreCase(primary)) return primary;
        return primary + "," + fallback;
    }
}
