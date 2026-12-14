package org.dromara.heron.article.image;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.intake.source.ApacheNewsTransport;
import org.dromara.heron.intake.source.NewsAddressPolicy;
import org.dromara.heron.intake.source.NewsTransport;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** 图文图源：搜索结果只是候选，选用时回查原始资料和许可后才下载。 */
@Slf4j
@Service
public class ArticleImageSources {
    /** 图源检索与授权回查规则版本；变化时必须让 visual.acquire 缓存失效。 */
    public static final String VERSION = "article-image-sources/5";
    /** Pixabay 文档要求检索结果缓存 24 小时；同 query 反复跑不再打上游，也避免高频调用触发风控。 */
    private static final Duration SEARCH_TTL = Duration.ofHours(24);
    /** 上游瞬断/风控失败的短时缓存；到期自动重试，避免一条稿里反复触发 403。 */
    private static final Duration FAILURE_TTL = Duration.ofMinutes(10);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String OPEN = "https://api.openverse.org/v1/images/";
    private static final String PEXELS = "https://api.pexels.com/v1/";
    private static final String PIXABAY = "https://pixabay.com/api/";
    private static final URI PEXELS_LICENSE = URI.create("https://www.pexels.com/license/");
    private static final URI PIXABAY_LICENSE = URI.create("https://pixabay.com/service/license-summary/");
    /** Pixabay 搜索词上限，和 API 文档一致。 */
    private static final int PIXABAY_QUERY_LIMIT = 100;
    private static final Set<String> COMMONS_ORIGINAL_TRACKING = Set.of(
        "utm_source=commons.wikimedia.org", "utm_campaign=imageinfo", "utm_content=original");
    private static final int SEARCH_LIMIT = 12;
    private static final int MAX_JSON = 1024 * 1024;
    private static final int MAX_IMAGE = 30 * 1024 * 1024;
    private final ApacheNewsTransport transport;
    private final String pexelsKey;
    private final String pixabayKey;
    static final String USER_AGENT = "heron-article/1.0";
    private final String userAgent;
    /** Redis 跨进程/重启共享 24h 检索缓存；不可用时退回进程内缓存，保证单测与无 Redis 场景可用。 */
    private final RedissonClient redisson;
    private final Map<String, CacheEntry> localCache = new ConcurrentHashMap<>();
    private static final String SEARCH_CACHE_PREFIX = "heron:article:image-search:";

    private record CacheEntry(String json, Instant expiresAt) { }

    /** 单测与脚本直连构造：没有 Redis 时只用进程内缓存，UA 不带联系方式。 */
    public ArticleImageSources(ApacheNewsTransport transport, String pexelsKey, String pixabayKey) {
        this(transport, pexelsKey, pixabayKey, "", null);
    }

    /** 评测与脚本直连构造：带上 UA 联系方式，请求形态与生产一致。 */
    public ArticleImageSources(ApacheNewsTransport transport, String pexelsKey, String pixabayKey, String contact) {
        this(transport, pexelsKey, pixabayKey, contact, null);
    }

    @Autowired
    public ArticleImageSources(ApacheNewsTransport transport,
                               @Value("${heron.article.pexels-api-key:${PEXELS_API_KEY:}}") String pexelsKey,
                               @Value("${heron.article.pixabay-api-key:${PIXABAY_API_KEY:}}") String pixabayKey,
                               @Value("${heron.article.image-contact:${ARTICLE_IMAGE_CONTACT:}}") String contact,
                               ObjectProvider<RedissonClient> redisson) {
        this.transport = transport;
        this.pexelsKey = pexelsKey.strip();
        this.pixabayKey = pixabayKey.strip();
        this.userAgent = userAgent(contact);
        this.redisson = redisson == null ? null : redisson.getIfAvailable();
        if (USER_AGENT.equals(userAgent)) {
            log.warn("未配置 ARTICLE_IMAGE_CONTACT：图片请求 UA 不带联系方式，Wikimedia 系图源更容易限流");
        }
    }

    /**
     * Wikimedia UA 政策要求「应用名/版本 (联系方式)」；其他图源带上也无副作用。
     * 联系方式来自配置，只收单行短文本，防止经配置注入请求头。
     */
    static String userAgent(String contact) {
        String value = contact == null ? "" : contact.strip();
        if (value.isEmpty()) return USER_AGENT;
        if (value.length() > 120 || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("ARTICLE_IMAGE_CONTACT 须为 120 字以内的单行文本");
        }
        return USER_AGENT + " (" + value + ")";
    }

    /** 固定图源单页检索；不下载、不接受调用者指定网络地址。 */
    public List<Candidate> search(String provider, String query) {
        if (query == null || query.isBlank() || query.length() > 120 || query.chars().anyMatch(Character::isISOControl)) {
            throw invalid("图文搜图关键词须为 1–120 字的单行文本");
        }
        String cacheKey = SEARCH_CACHE_PREFIX + Objects.toString(provider, "") + ":" + DigestUtil.sha256Hex(query.strip());
        List<Candidate> cached = readSearchCache(cacheKey);
        if (cached != null) {
            log.info("图文搜图命中缓存 provider={} accepted={}", provider, cached.size());
            return cached;
        }
        String term = encode(query.strip());
        try {
            JsonNode rows = switch (Objects.toString(provider, "")) {
                case "openverse" -> fetchJson(OPEN + "?q=" + term + "&license=by,cc0&source=wikimedia&page_size=" + SEARCH_LIMIT, Map.of()).path("results");
                case "pexels" -> fetchJson(PEXELS + "search?query=" + term + "&per_page=" + SEARCH_LIMIT, pexelsAuth()).path("photos");
                case "pixabay" -> {
                    if (query.strip().length() > PIXABAY_QUERY_LIMIT) throw invalid("Pixabay 图源关键词不得超过 100 字");
                    yield fetchJson(PIXABAY + "?key=" + encode(requirePixabayKey()) + "&q=" + term
                        + "&image_type=photo&safesearch=true&per_page=" + SEARCH_LIMIT, Map.of()).path("hits");
                }
                default -> throw invalid("图源只支持 openverse、pexels 或 pixabay");
            };
            if (!rows.isArray()) throw upstream("图源搜索响应缺少结果列表");
            var results = new ArrayList<Candidate>();
            for (int i = 0; i < Math.min(rows.size(), SEARCH_LIMIT); i++) {
                Candidate item = switch (Objects.toString(provider, "")) {
                    case "pexels" -> pexelsCandidate(rows.get(i));
                    case "pixabay" -> pixabayCandidate(rows.get(i));
                    default -> openverseCandidate(rows.get(i));
                };
                if (item != null) results.add(item);
            }
            log.info("图文搜图完成 provider={} accepted={} returned={}", provider, results.size(), rows.size());
            var copy = List.copyOf(results);
            writeSearchCache(cacheKey, copy);
            return copy;
        } catch (HeronBusinessException e) {
            // 上游瞬断/风控失败短时缓存，避免一条稿里同一 query 反复触发 403；授权与参数类错误不缓存。
            if ("article_image_upstream".equals(e.getCode())) writeFailureCache(cacheKey, e.getMessage());
            throw e;
        }
    }

    /** 按图源 ID 验证授权和文件身份；凭据仅发给 Pexels API，不发给下载主机。 */
    public VerifiedImage load(String provider, String id) {
        return switch (Objects.toString(provider, "")) {
            case "openverse" -> loadOpenverse(id);
            case "pexels" -> loadPexels(id);
            case "pixabay" -> loadPixabay(id);
            default -> throw invalid("图源只支持 openverse、pexels 或 pixabay");
        };
    }

    private VerifiedImage loadPexels(String id) {
        if (!numericId(id)) throw invalid("Pexels 图片 ID 不合法");
        JsonNode image = fetchJson(PEXELS + "photos/" + id, pexelsAuth());
        Candidate item = pexelsCandidate(image);
        URI author = https(text(image, "photographer_url"), "www.pexels.com");
        URI asset = https(text(image.path("src"), "large"), "images.pexels.com");
        if (item == null || !id.equals(item.id()) || author == null || !author.getPath().startsWith("/@")
            || asset == null || !asset.getPath().startsWith("/photos/" + id + "/")) {
            throw license("Pexels 图片 " + id + " 的来源、摄影师或文件身份无法确认");
        }
        return download(item, item.creator(), author, asset, PEXELS_LICENSE, item.sourcePage(), item.creator());
    }

    private VerifiedImage loadOpenverse(String id) {
        if (!openverseId(id)) throw invalid("Openverse 图片 ID 不合法");
        JsonNode result = fetchJson(OPEN + id + "/", Map.of());
        Candidate item = openverseCandidate(result);
        if (item == null || !id.equals(item.id())) throw license("Openverse 图片 " + id + " 没有可核验的 Commons 来源或许可");
        String pageId = commonsPageId(item.sourcePage());
        String pageParam = pageId == null ? "titles=" + encode(item.sourcePage().getPath().substring("/wiki/".length()))
            : "pageids=" + pageId;
        String endpoint = "https://commons.wikimedia.org/w/api.php?action=query&format=json&formatversion=2&prop=imageinfo"
            + "&iiprop=url%7Cextmetadata&iiextmetadatafilter=LicenseUrl%7CArtist%7CAttribution%7CRestrictions&" + pageParam;
        JsonNode pages = fetchJson(endpoint, Map.of()).path("query").path("pages");
        JsonNode page = pages.path(0);
        JsonNode info = page.path("imageinfo").path(0);
        JsonNode metadata = info.path("extmetadata");
        URI published = https(text(info, "url"), "upload.wikimedia.org");
        URI indexed = https(text(result, "url"), "upload.wikimedia.org");
        URI evidence = https(text(info, "descriptionurl"), "commons.wikimedia.org");
        URI licenseUrl = ccUrl(meta(metadata, "LicenseUrl"));
        URI hintedLicense = ccUrl(text(result, "license_url"));
        String creator = plain(meta(metadata, "Artist"));
        String customCredit = meta(metadata, "Attribution");
        boolean matchedPage = commonsFilePage(evidence) && (pageId == null ? samePath(evidence, item.sourcePage())
            : pageId.equals(page.path("pageid").asString("")));
        if (pages.size() != 1 || !matchedPage || !sameCommonsOriginal(published, indexed)
            || licenseUrl == null || !licenseUrl.equals(hintedLicense) || !meta(metadata, "Restrictions").isBlank()
            || customCredit.contains("<") || ("CC-BY".equals(item.license()) && creator.isBlank() && customCredit.isBlank())) {
            throw license("Openverse 图片 " + id + " 的 Commons 原页授权或文件与索引不一致，或存在需人工处理的限制或署名");
        }
        return download(new Candidate(item.provider(), item.id(), item.title(), creator, item.license(), evidence), creator,
            null, published, licenseUrl, evidence, customCredit.isBlank() ? creator : plain(customCredit));
    }

    /** Pixabay 没有独立详情端点，同一个搜索端点用 id 参数回查单图。 */
    private VerifiedImage loadPixabay(String id) {
        if (!numericId(id)) throw invalid("Pixabay 图片 ID 不合法");
        JsonNode hits = fetchJson(PIXABAY + "?key=" + encode(requirePixabayKey()) + "&id=" + id, Map.of()).path("hits");
        if (!hits.isArray()) throw upstream("Pixabay 回查响应缺少结果列表");
        if (hits.size() != 1) throw license("Pixabay 图片 " + id + " 的回查结果不唯一");
        JsonNode image = hits.get(0);
        Candidate item = pixabayCandidate(image);
        String user = text(image, "user");
        String userId = text(image, "user_id");
        if (!pixabayUser(user) || !numericId(userId)) throw license("Pixabay 图片 " + id + " 的作者信息无法确认");
        URI creatorUrl = https("https://pixabay.com/users/" + user + "-" + userId + "/", "pixabay.com");
        // 文档示例是 pixabay.com/get/…；若现网改用 CDN，只调整这里的主机与路径白名单。
        URI asset = https(text(image, "largeImageURL"), "pixabay.com");
        if (item == null || !id.equals(item.id()) || creatorUrl == null
            || !creatorUrl.getPath().equals("/users/" + user + "-" + userId + "/")
            || asset == null || !asset.getPath().startsWith("/get/") || asset.getRawQuery() != null) {
            throw license("Pixabay 图片 " + id + " 的来源、作者或文件身份无法确认");
        }
        return download(item, item.creator(), creatorUrl, asset, PIXABAY_LICENSE, item.sourcePage(), item.creator());
    }

    private VerifiedImage download(Candidate item, String creator, URI creatorUrl, URI asset, URI terms, URI evidence, String credit) {
        var response = request(asset, Map.of(), MAX_IMAGE);
        String type = mediaType(response.contentType());
        if (!Set.of("image/jpeg", "image/png").contains(type)) {
            throw upstream("图源 " + item.provider() + " 图片 " + item.id() + " 未返回 JPEG/PNG");
        }
        return new VerifiedImage(item.provider(), item.id(), item.title(), creator, creatorUrl, item.sourcePage(), asset,
            item.license(), terms, evidence, credit, type, response.body());
    }

    /** Openverse 里混有 SVG/WebP；发布包只收可直接渲染的 JPEG/PNG。 */
    private static boolean raster(URI asset) {
        String path = asset.getPath().toLowerCase();
        return path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png");
    }

    private static Candidate pexelsCandidate(JsonNode node) {        String id = node.path("id").isIntegralNumber() ? node.path("id").asString() : "";
        String creator = text(node, "photographer");
        URI page = https(text(node, "url"), "www.pexels.com");
        if (!numericId(id) || creator.isBlank() || page == null || !page.getPath().startsWith("/photo/")
            || !page.getPath().matches("/photo/(?:[^/]+-)?" + id + "/?")) return null;
        return new Candidate("pexels", id, text(node, "alt"), creator, "PEXELS", page);
    }

    private static Candidate pixabayCandidate(JsonNode node) {
        String id = node.path("id").isIntegralNumber() ? node.path("id").asString() : "";
        String creator = text(node, "user");
        URI page = https(text(node, "pageURL"), "pixabay.com");
        if (!numericId(id) || !pixabayUser(creator) || page == null || page.getRawQuery() != null
            || !page.getPath().matches("(?:/photos|/illustrations|/vectors|/[a-z]{2,3})?/[^/]+-" + id + "/")) return null;
        return new Candidate("pixabay", id, text(node, "tags"), creator, "PIXABAY", page);
    }

    private static Candidate openverseCandidate(JsonNode node) {
        String id = text(node, "id");
        String kind = text(node, "license");
        URI page = https(text(node, "foreign_landing_url"), "commons.wikimedia.org");
        URI asset = https(text(node, "url"), "upload.wikimedia.org");
        URI terms = ccUrl(text(node, "license_url"));
        if (!openverseId(id) || !node.path("mature").isBoolean() || node.path("mature").asBoolean()
            || (!commonsFilePage(page) && commonsPageId(page) == null) || asset == null
            || !asset.getPath().startsWith("/wikipedia/commons/") || terms == null || !raster(asset)) return null;
        // Openverse 索引里的标题偶尔夹带 HTML（如 <div class='fn'>…</div>），署名行必须用纯文本。
        String title = plain(text(node, "title"));
        String creator = plain(text(node, "creator"));
        if ("cc0".equals(kind) && "/publicdomain/zero/1.0/".equals(terms.getPath())) {
            return new Candidate("openverse", id, title, creator, "CC0", page);
        }
        return "by".equals(kind) && terms.getPath().matches("/licenses/by/(?:2\\.0|2\\.5|3\\.0|4\\.0)/")
            ? new Candidate("openverse", id, title, creator, "CC-BY", page) : null;
    }

    /** 检索缓存：优先 Redis（跨进程、重启不丢、按 Pixabay 文档缓存 24h），Redis 异常时退回进程内。 */
    private List<Candidate> readSearchCache(String key) {
        String json = readCacheJson(key);
        if (json == null) return null;
        try {
            JsonNode node = JSON.readTree(json);
            if (node.isArray()) return candidatesFrom(node);
            if (node.has("error")) throw upstream(node.path("error").asString(""));
            throw new IllegalArgumentException("图源检索缓存既不是数组也没有错误信息");
        } catch (HeronBusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("图源检索缓存损坏，忽略 key={} reason={}", key, e.getMessage());
            return null;
        }
    }

    private String readCacheJson(String key) {
        try {
            if (redisson != null) {
                RBucket<String> bucket = redisson.getBucket(key);
                String json = bucket.get();
                if (json != null) return json;
            }
        } catch (RuntimeException e) {
            log.warn("图源检索缓存读取失败，回退进程内缓存 key={} reason={}", key, e.getMessage());
        }
        CacheEntry entry = localCache.get(key);
        return entry != null && entry.expiresAt().isAfter(Instant.now()) ? entry.json() : null;
    }

    private void writeSearchCache(String key, List<Candidate> results) {
        writeCacheJson(key, candidatesJson(results), SEARCH_TTL);
    }

    private void writeFailureCache(String key, String message) {
        String json = JSON.createObjectNode().put("error", message == null ? "" : message).toString();
        writeCacheJson(key, json, FAILURE_TTL);
    }

    private void writeCacheJson(String key, String json, Duration ttl) {
        try {
            if (redisson != null) {
                redisson.getBucket(key).set(json, ttl);
                return;
            }
        } catch (RuntimeException e) {
            log.warn("图源检索缓存写入失败，仅保留进程内缓存 key={} reason={}", key, e.getMessage());
        }
        localCache.put(key, new CacheEntry(json, Instant.now().plus(ttl)));
    }

    private static String candidatesJson(List<Candidate> results) {
        var array = JSON.createArrayNode();
        for (Candidate candidate : results) {
            array.addObject().put("provider", candidate.provider()).put("id", candidate.id())
                .put("title", candidate.title()).put("creator", candidate.creator())
                .put("license", candidate.license()).put("sourcePage", candidate.sourcePage().toString());
        }
        return array.toString();
    }

    private static List<Candidate> candidatesFrom(JsonNode array) {
        var results = new ArrayList<Candidate>(array.size());
        for (JsonNode node : array) {
            results.add(new Candidate(node.path("provider").asString(""), node.path("id").asString(""),
                node.path("title").asString(""), node.path("creator").asString(""),
                node.path("license").asString(""), URI.create(node.path("sourcePage").asString(""))));
        }
        return List.copyOf(results);
    }

    private JsonNode fetchJson(String url, Map<String, String> headers) {
        var response = request(URI.create(url), headers, MAX_JSON);
        if (!"application/json".equals(mediaType(response.contentType()))) throw upstream("图源 API 未返回 JSON");
        try {
            return JSON.readTree(response.body());
        } catch (JacksonException e) {
            throw upstream("图源 API 返回的 JSON 无法解析");
        }
    }

    private NewsTransport.Response request(URI url, Map<String, String> headers, int maxBytes) {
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

    private Map<String, String> pexelsAuth() {
        if (pexelsKey.isEmpty()) throw new HeronBusinessException(503, "article_pexels_not_configured", "尚未配置 PEXELS_API_KEY");
        return Map.of("Authorization", pexelsKey);
    }

    private String requirePixabayKey() {
        if (pixabayKey.isEmpty()) throw new HeronBusinessException(503, "article_pixabay_not_configured", "尚未配置 PIXABAY_API_KEY");
        return pixabayKey;
    }

    private static URI https(String value, String host) {
        try {
            URI url = URI.create(value);
            return "https".equalsIgnoreCase(url.getScheme()) && host.equalsIgnoreCase(url.getHost()) && url.getRawUserInfo() == null
                && url.getPort() == -1 && url.getRawFragment() == null && url.getPath().startsWith("/") ? url : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static URI ccUrl(String value) {
        String secure = value.startsWith("http://") ? "https://" + value.substring(7) : value;
        URI url = https(secure, "creativecommons.org");
        if (url == null || url.getRawQuery() != null) return null;
        String path = url.getRawPath().replaceFirst("/deed\\.[a-zA-Z]{2,3}(?:-[a-zA-Z0-9]{2,8})*/?$", "");
        if (!path.matches("/(?:publicdomain/zero/1\\.0|licenses/by/(?:2\\.0|2\\.5|3\\.0|4\\.0))/?")) return null;
        return URI.create("https://creativecommons.org" + (path.endsWith("/") ? path : path + "/"));
    }

    private static boolean commonsFilePage(URI page) {
        return page != null && page.getRawQuery() == null && page.getPath().startsWith("/wiki/File:");
    }

    private static String commonsPageId(URI page) {
        if (page == null || !"/w/index.php".equals(page.getPath())) return null;
        String query = page.getRawQuery();
        return query != null && query.matches("curid=[1-9][0-9]{0,17}") ? query.substring("curid=".length()) : null;
    }

    private static boolean samePath(URI left, URI right) {
        return left != null && right != null && left.getHost().equalsIgnoreCase(right.getHost())
            && left.getRawQuery() == null && right.getRawQuery() == null && left.getPath().equals(right.getPath());
    }

    /** Commons 给原文件 URL 加的固定统计参数不改变文件身份；Openverse 索引和原页都可能带这组参数。 */
    private static boolean sameCommonsOriginal(URI published, URI indexed) {
        if (published == null || indexed == null
            || !published.getHost().equalsIgnoreCase(indexed.getHost()) || !published.getPath().equals(indexed.getPath())) return false;
        return commonsTrackingOnly(published) && commonsTrackingOnly(indexed);
    }

    private static boolean commonsTrackingOnly(URI uri) {
        if (uri.getRawQuery() == null) return true;
        String[] query = uri.getRawQuery().split("&", -1);
        return query.length == COMMONS_ORIGINAL_TRACKING.size() && Set.copyOf(List.of(query)).equals(COMMONS_ORIGINAL_TRACKING);
    }

    private static boolean numericId(String id) { return id != null && id.matches("[1-9][0-9]{0,17}"); }

    /** Pixabay 用户名会拼进主页路径；只接受不需要转义的可见字符。 */
    private static boolean pixabayUser(String user) { return user != null && user.matches("[A-Za-z0-9_.-]{1,60}"); }

    private static boolean openverseId(String id) {
        return id != null && id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    }

    private static String meta(JsonNode metadata, String name) { return text(metadata.path(name), "value"); }
    private static String text(JsonNode node, String field) { return node.path(field).asString("").strip(); }
    private static String plain(String value) { return HtmlUtils.htmlUnescape(value.replaceAll("<[^>]*>", "")).strip(); }
    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
    private static String mediaType(String type) { return type == null ? "" : type.split(";", 2)[0].strip().toLowerCase(Locale.ROOT); }
    private static HeronBusinessException invalid(String message) { return new HeronBusinessException(400, "article_image_input", message); }
    private static HeronBusinessException license(String message) { return new HeronBusinessException(409, "article_image_license", "图片版权闸：" + message); }
    private static HeronBusinessException upstream(String message) { return new HeronBusinessException(502, "article_image_upstream", message); }

    /** 发布与导出使用的图源显示名；openverse 的实际来源是 Wikimedia Commons。 */
    public static String sourceLabel(String provider) {
        return switch (Objects.toString(provider, "")) {
            case "pexels" -> "Pexels";
            case "pixabay" -> "Pixabay";
            default -> "Wikimedia Commons";
        };
    }

    /** 搜索候选；其中的许可仅供选择参考。 */
    public record Candidate(String provider, String id, String title, String creator, String license, URI sourcePage) { }

    /** 来源回查通过并下载的图，进入组装前还要校验真实图片。 */
    public record VerifiedImage(String provider, String id, String title, String creator, URI creatorUrl, URI sourcePage,
                         URI imageUrl, String license, URI licenseUrl, URI evidence, String credit, String mediaType, byte[] bytes) { }
}
