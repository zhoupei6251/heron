package org.dromara.heron.config.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 出网代理：只对精确命中的域名走代理，其余域名一律直连（{@code heron.network}）。
 *
 * <p>本机 Clash 等 fake-ip 代理下，DNS 返回 198.18.x 会被 {@code NewsAddressPolicy} 拒绝，
 * 所以走代理的域名必须列入 {@link #proxyHosts}，由代理侧解析；不在清单内的域名不会使用代理。
 */
@Data
@ConfigurationProperties(prefix = "heron.network")
public class HeronNetworkProperties {

    /** HTTP 代理基址，如 {@code http://127.0.0.1:7897}；空表示全部直连。 */
    private String proxy = "";

    /** 走代理的精确主机名清单；不做通配符与后缀匹配，与新闻来源白名单同一约定。 */
    private List<String> proxyHosts = new ArrayList<>();
}
