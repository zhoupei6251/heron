package org.dromara.heron.content.source;

import lombok.extern.slf4j.Slf4j;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.HttpRoute;
import org.apache.hc.client5.http.SchemePortResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.DefaultSchemePortResolver;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManager;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.routing.HttpRoutePlanner;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.HttpHost;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.apache.hc.core5.net.NamedEndpoint;
import org.apache.hc.core5.util.Timeout;
import org.dromara.heron.config.properties.HeronNetworkProperties;
import org.dromara.heron.domain.HeronBusinessException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.dromara.heron.content.source.NewsSourceFetcher;

/**
 * 出网传输：一次调用只连接策略刚验证过的那个地址。
 * 自动重定向、自动重试与自动解压全部关闭，逐跳校验与体积上限由 NewsSourceFetcher 负责。
 *
 * <p>部署可配 HTTP 代理，但只作用于 {@code heron.network.proxy-hosts} 精确命中的域名：
 * 命中时连接走代理并由代理侧解析 DNS（本机 Clash fake-ip 不会进入本地地址闸），其余域名保持直连。
 */
@Slf4j
public final class ApacheNewsTransport implements NewsTransport, NewsTransport.Resolver, AutoCloseable {

    private static final Timeout CONNECT_TIMEOUT = Timeout.ofSeconds(3);
    private static final Timeout RESPONSE_TIMEOUT = Timeout.ofSeconds(10);
    private static final ThreadLocal<Map<String, InetAddress>> PINS = ThreadLocal.withInitial(HashMap::new);

    private final PoolingHttpClientConnectionManager manager;
    private final CloseableHttpClient client;
    /** 出网代理；null 表示全部直连。 */
    private final HttpHost proxy;
    private final InetAddress proxyAddress;
    /** 走代理的精确主机清单（小写）；其余域名一律直连。 */
    private final Set<String> proxyHosts;

    public ApacheNewsTransport() {
        this(null);
    }

    /**
     * @param network 出网代理配置；null 或空清单表示全部直连
     */
    public ApacheNewsTransport(HeronNetworkProperties network) {
        String proxyUrl = network == null ? "" : Objects.toString(network.getProxy(), "").strip();
        Set<String> hosts = new HashSet<>();
        HttpHost parsedProxy = null;
        InetAddress parsedAddress = null;
        if (!proxyUrl.isEmpty()) {
            URI uri;
            try {
                uri = URI.create(proxyUrl);
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("heron.network.proxy 不是合法的 http://host:port: " + proxyUrl, e);
            }
            String path = uri.getRawPath() == null ? "" : uri.getRawPath();
            if (!"http".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getPort() < 1
                || uri.getRawUserInfo() != null || !(path.isEmpty() || "/".equals(path))
                || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                throw new IllegalStateException("heron.network.proxy 只接受 http://host:port: " + proxyUrl);
            }
            try {
                parsedProxy = new HttpHost("http", uri.getHost(), uri.getPort());
                parsedAddress = InetAddress.getByName(uri.getHost());
            } catch (UnknownHostException e) {
                throw new IllegalStateException("heron.network.proxy 主机无法解析: " + uri.getHost(), e);
            }
            for (String entry : network.getProxyHosts()) {
                if (entry != null && !entry.isBlank()) hosts.add(entry.strip().toLowerCase(Locale.ROOT));
            }
        }
        this.proxy = parsedProxy;
        this.proxyAddress = parsedAddress;
        this.proxyHosts = Set.copyOf(hosts);
        DnsResolver pinned = new DnsResolver() {
            @Override
            public InetAddress[] resolve(String host) throws UnknownHostException {
                // 代理连接的目标是代理本身，不在 PINS 里钉定；直连目标仍然只接受策略校验过的地址。
                if (proxy != null && proxy.getHostName().equalsIgnoreCase(host)) {
                    return new InetAddress[] {proxyAddress};
                }
                InetAddress address = PINS.get().get(host);
                if (address == null) throw new UnknownHostException("来源地址未经策略校验，拒绝解析: " + host);
                return new InetAddress[] {address};
            }

            @Override
            public String resolveCanonicalHostname(String host) {
                return host;
            }
        };
        SchemePortResolver ports = DefaultSchemePortResolver.INSTANCE;
        HttpRoutePlanner routes = (target, context) -> {
            boolean secure = "https".equalsIgnoreCase(target.getSchemeName());
            // URI 省略端口时默认路线会按协议补 80/443，自定义路线也必须补，否则 HttpRoute 拒绝负端口。
            HttpHost resolved = target.getPort() < 0
                ? new HttpHost(target.getSchemeName(), target.getHostName(), ports.resolve(target))
                : target;
            // 直连用目标路线；命中代理清单时把代理作为连接跳点，HTTPS 由 CONNECT 隧道到目标。
            return viaProxy(resolved.getHostName())
                ? new HttpRoute(resolved, (NamedEndpoint) null, (InetAddress) null, proxy, secure)
                : new HttpRoute(resolved, (NamedEndpoint) null, (InetAddress) null, secure);
        };
        this.manager = PoolingHttpClientConnectionManagerBuilder.create().setDnsResolver(pinned).build();
        this.client = HttpClients.custom().setConnectionManager(manager).setRoutePlanner(routes)
            .disableRedirectHandling().disableAutomaticRetries().disableContentCompression()
            .setDefaultRequestConfig(RequestConfig.custom()
                .setConnectTimeout(CONNECT_TIMEOUT).setResponseTimeout(RESPONSE_TIMEOUT)
                .setRedirectsEnabled(false).build())
            .build();
    }

    @Override
    public List<InetAddress> resolve(String host) throws IOException {
        return List.of(InetAddress.getAllByName(host));
    }

    /** true 表示该主机按部署配置走代理：由代理侧解析，调用方不要本地解析与地址钉定。 */
    @Override
    public boolean viaProxy(String host) {
        return proxy != null && host != null && proxyHosts.contains(host.toLowerCase(Locale.ROOT));
    }

    /** 启动自检：只探代理端口是否可连，失败只告警不阻断启动。 */
    public void probeProxy() {
        if (proxy == null) {
            log.info("出网代理未配置，所有域名直连");
            return;
        }
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(proxyAddress, proxy.getPort()), 1500);
            log.info("出网代理可用 proxy={} 代理域名={}", proxy, proxyHosts);
        } catch (IOException e) {
            log.warn("出网代理不可用 proxy={} reason={}；代理域名将无法出网，其余域名仍直连", proxy, e.getMessage());
        }
    }

    @Override
    public NewsTransport.Response get(NewsTransport.Request request) throws IOException {
        return get(request, Map.of(), NewsSourceFetcher.MAX_RAW_BYTES, false);
    }

    /** 图源客户端可指定凭据和字节上限；仍然禁用自动重定向与解压。 */
    public NewsTransport.Response get(NewsTransport.Request request, Map<String, String> headers, int maxBytes) throws IOException {
        return get(request, headers, maxBytes, true);
    }

    private NewsTransport.Response get(NewsTransport.Request request, Map<String, String> headers,
                                       int maxBytes, boolean mediaRequest) throws IOException {
        String host = NewsUrlPolicy.hostOf(request.url());
        // 走代理的主机由代理侧解析；只有直连才写入策略钉定的地址。
        if (!viaProxy(host)) PINS.get().put(host, request.pinned());
        HttpGet get = new HttpGet(request.url());
        // 热榜站点按 UA + 同源 Referer 做基础风控；RSS 源多这两个头无副作用。
        if (mediaRequest) {
            get.setHeader("User-Agent", "ArticleAssetClient/1.0");
            headers.forEach(get::setHeader);
        } else {
            get.setHeader("User-Agent", "Mozilla/5.0");
            get.setHeader("Referer", "https://" + host + "/");
        }
        try {
            return client.execute(get, response -> {
                Header location = response.getFirstHeader("Location");
                Header encoding = response.getFirstHeader("Content-Encoding");
                Header contentType = response.getFirstHeader("Content-Type");
                try {
                    return new NewsTransport.Response(response.getCode(),
                        location == null ? null : location.getValue(),
                        encoding == null ? null : encoding.getValue(),
                        contentType == null ? null : contentType.getValue(), read(response.getEntity(), maxBytes, mediaRequest));
                } catch (IOException | RuntimeException e) {
                    if (mediaRequest) get.cancel();
                    throw e;
                } finally {
                    if (!mediaRequest) EntityUtils.consume(response.getEntity());
                }
            });
        } finally {
            PINS.get().clear();
        }
    }

    private byte[] read(HttpEntity entity, int maxBytes, boolean mediaRequest) throws IOException {
        if (entity == null) return new byte[0];
        if (entity.getContentLength() > maxBytes) throw tooLarge(maxBytes, mediaRequest);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        var content = entity.getContent();
        byte[] chunk = new byte[8192];
        int read;
        while ((read = content.read(chunk)) != -1) {
            if (buffer.size() + read > maxBytes) throw tooLarge(maxBytes, mediaRequest);
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }

    private static HeronBusinessException tooLarge(int maxBytes, boolean mediaRequest) {
        return mediaRequest ? new HeronBusinessException(502, "article_image_response_too_large", "图源响应超过 " + maxBytes + " 字节")
            : new HeronBusinessException(502, "news_source_too_large", "来源响应体超过 1 MiB 上限");
    }

    @Override
    public void close() throws IOException {
        client.close();
        manager.close();
    }
}
