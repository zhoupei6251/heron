package org.dromara.heron.article.image;

import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.intake.source.ApacheNewsTransport;
import org.dromara.heron.intake.source.NewsAddressPolicy;
import org.dromara.heron.intake.source.NewsTransport;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 图源请求的公共层：地址闸与代理绕行、请求头、JSON 读取、图片下载与格式校验。
 *
 * <p>每个图源实现只解析自己的响应；出网策略只有这一份，新增图库不会绕过公网地址校验。
 */
@Slf4j
final class ImageSourceHttp {

    static final int MAX_JSON = 1024 * 1024;
    static final int MAX_IMAGE = 30 * 1024 * 1024;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** Commons 原文件 URL 的固定统计参数不改变文件身份。 */
    private static final Set<String> COMMONS_ORIGINAL_TRACKING = Set.of(
        "utm_source=commons.wikimedia.org", "utm_campaign=imageinfo", "utm_content=original");

    private final ApacheNewsTransport transport;
    private final String userAgent;

    ImageSourceHttp(ApacheNewsTransport transport, String userAgent) {
        this.transport = transport;
        this.userAgent = userAgent;
    }

    JsonNode fetchJson(String url, Map<String, String> headers) {
        var response = request(URI.create(url), headers, MAX_JSON);
        if (!"application/json".equals(mediaType(response.contentType()))) throw upstream("图源 API 未返回 JSON");
        try {
            return JSON.readTree(response.body());
        } catch (JacksonException e) {
            throw upstream("图源 API 返回的 JSON 无法解析");
        }
    }

    NewsTransport.Response request(URI url, Map<String, String> headers, int maxBytes) {
        try {
            String host = url.getHost();
            // 配置走代理的图源主机由代理侧解析：本地 fake-ip 不进地址闸，也不再钉定直连地址。
            var address = transport.viaProxy(host) ? null
                : NewsAddressPolicy.requirePublic(transport.resolve(host), host).getFirst();
            var merged = new LinkedHashMap<String, String>(headers);
            merged.putIfAbsent("User-Agent", userAgent);
            var response = transport.get(new NewsTransport.Request(url, address), merged, maxBytes);
            if (response.status() != 200) {
                // 403 且非 JSON 通常是 Cloudflare 挑战页：浏览器能过，API 客户端过不了，按 key 被风控归因。
                String hint = response.status() == 403 ? "（Cloudflare 挑战页：该 key 被风控，浏览器能打开不代表 API 客户端能过）" : "";
                String message = "图源 " + host + " 返回 HTTP " + response.status() + hint + "，未跟随重定向";
                // 429 保留原状态码：调用方据此退避后再试，而不是在限流窗口里立刻重打。
                if (response.status() == 429) throw new HeronBusinessException(429, "article_image_upstream", message);
                throw upstream(message);
            }
            if (response.contentEncoding() != null && !"identity".equalsIgnoreCase(response.contentEncoding())) {
                throw upstream("图源 " + host + " 返回未支持的响应编码");
            }
            if (response.body().length == 0 || response.body().length > maxBytes) throw upstream("图源响应为空或超过上限");
            return response;
        } catch (IOException e) {
            log.warn("图源请求失败 host={} exception={}", url.getHost(), e.getClass().getSimpleName());
            throw upstream("图源连接失败：" + url.getHost());
        }
    }

    /** 下载已核验的图片；只收可直接渲染的 JPEG/PNG。 */
    ArticleImageSources.VerifiedImage download(ArticleImageSources.Candidate item, String creator, URI creatorUrl,
                                               URI asset, URI terms, URI evidence, String credit) {
        var response = request(asset, Map.of(), MAX_IMAGE);
        String type = mediaType(response.contentType());
        if (!Set.of("image/jpeg", "image/png").contains(type)) {
            throw upstream("图源 " + item.provider() + " 图片 " + item.id() + " 未返回 JPEG/PNG");
        }
        return new ArticleImageSources.VerifiedImage(item.provider(), item.id(), item.title(), creator, creatorUrl,
            item.sourcePage(), asset, item.license(), terms, evidence, credit, type, response.body());
    }

    // ---------------------------------------------------------------- 共用校验

    static URI https(String value, String host) {
        try {
            URI url = URI.create(value);
            return "https".equalsIgnoreCase(url.getScheme()) && host.equalsIgnoreCase(url.getHost()) && url.getRawUserInfo() == null
                && url.getPort() == -1 && url.getRawFragment() == null && url.getPath().startsWith("/") ? url : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** 许可链接白名单：CC0 与 CC BY / CC BY-SA 2.0–4.0；其余（NC、ND、未知）一律 null。 */
    static URI ccUrl(String value) {
        if (value == null || value.isBlank()) return null;
        String secure = value.startsWith("http://") ? "https://" + value.substring(7) : value;
        URI url = https(secure, "creativecommons.org");
        if (url == null || url.getRawQuery() != null) return null;
        String path = url.getRawPath().replaceFirst("/deed\\.[a-zA-Z]{2,3}(?:-[a-zA-Z0-9]{2,8})*/?$", "");
        if (!path.matches("/(?:publicdomain/zero/1\\.0|licenses/by(?:-sa)?/(?:2\\.0|2\\.5|3\\.0|4\\.0))/?")) return null;
        return URI.create("https://creativecommons.org" + (path.endsWith("/") ? path : path + "/"));
    }

    /** 署名行里的许可名：由规范许可链接推出，与素材档案的 license 一一对应。 */
    static String licenseName(URI licenseUrl) {
        if (licenseUrl == null) return "";
        String path = licenseUrl.getPath();
        if (path.startsWith("/publicdomain/zero/1.0")) return "CC0 1.0";
        String version = Set.of("/2.0/", "/2.5/", "/3.0/", "/4.0/").stream()
            .filter(path::contains).findFirst().orElse("/4.0/").substring(1, 4);
        return (path.startsWith("/licenses/by-sa/") ? "CC BY-SA " : "CC BY ") + version;
    }

    /**
     * 署名行：作者（可选）/ 许可名（许可链接）。
     *
     * <p>CC BY 要求保留作者，CC BY-SA 只要求注明许可与链接；作者缺失时不留空占位。
     */
    static String creditLine(String author, URI licenseUrl) {
        String name = licenseName(licenseUrl);
        String license = name.isBlank() ? "" : name + "（" + licenseUrl + "）";
        String who = author == null ? "" : author.strip();
        if (who.isBlank()) return license;
        return license.isBlank() ? who : who + " / " + license;
    }

    static boolean commonsFilePage(URI page) {
        return page != null && page.getRawQuery() == null && page.getPath().startsWith("/wiki/File:");
    }

    static String commonsPageId(URI page) {
        if (page == null || !"/w/index.php".equals(page.getPath())) return null;
        String query = page.getRawQuery();
        return query != null && query.matches("curid=[1-9][0-9]{0,17}") ? query.substring("curid=".length()) : null;
    }

    static boolean samePath(URI left, URI right) {
        return left != null && right != null && left.getHost().equalsIgnoreCase(right.getHost())
            && left.getRawQuery() == null && right.getRawQuery() == null && left.getPath().equals(right.getPath());
    }

    /** Commons 给原文件 URL 加的固定统计参数不改变文件身份；索引和原页都可能带这组参数。 */
    static boolean sameCommonsOriginal(URI published, URI indexed) {
        if (published == null || indexed == null
            || !published.getHost().equalsIgnoreCase(indexed.getHost()) || !published.getPath().equals(indexed.getPath())) return false;
        return commonsTrackingOnly(published) && commonsTrackingOnly(indexed);
    }

    private static boolean commonsTrackingOnly(URI uri) {
        if (uri.getRawQuery() == null) return true;
        String[] query = uri.getRawQuery().split("&", -1);
        return query.length == COMMONS_ORIGINAL_TRACKING.size() && Set.copyOf(List.of(query)).equals(COMMONS_ORIGINAL_TRACKING);
    }

    static boolean numericId(String id) { return id != null && id.matches("[1-9][0-9]{0,17}"); }

    /** Pixabay 用户名会拼进主页路径；只接受不需要转义的可见字符。 */
    static boolean pixabayUser(String user) { return user != null && user.matches("[A-Za-z0-9_.-]{1,60}"); }

    static boolean openverseId(String id) {
        return id != null && id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    }

    /** 发布包只收可直接渲染的 JPEG/PNG。 */
    static boolean raster(URI asset) {
        String path = asset.getPath().toLowerCase(Locale.ROOT);
        return path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png");
    }

    static String meta(JsonNode metadata, String name) { return text(metadata.path(name), "value"); }
    static String text(JsonNode node, String field) { return node.path(field).asString("").strip(); }
    static String plain(String value) { return HtmlUtils.htmlUnescape(value.replaceAll("<[^>]*>", "")).strip(); }
    static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
    static String mediaType(String type) { return type == null ? "" : type.split(";", 2)[0].strip().toLowerCase(Locale.ROOT); }
    static HeronBusinessException invalid(String message) { return new HeronBusinessException(400, "article_image_input", message); }
    static HeronBusinessException license(String message) { return new HeronBusinessException(409, "article_image_license", "图片版权闸：" + message); }
    static HeronBusinessException upstream(String message) { return new HeronBusinessException(502, "article_image_upstream", message); }
}
