package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashSet;
import java.util.Set;

/** 头条图文发布边界：Prepare 可离线，Submit 只对白名单账号和显式开启的线上开关开放。 */
@Data
@ConfigurationProperties(prefix = "heron.publish.toutiao")
public class ArticlePublishProperties {
    private int requestTimeoutSeconds = 240;
    private boolean reconcileEnabled = true;
    private boolean liveEnabled = false;
    private Set<String> allowedAccounts = new LinkedHashSet<>();
    private String browserProfileConfig;
    private String script = "data/tools/toutiao/publish.mjs";
    private long maxImageBytes = 5 * 1024 * 1024;
}
