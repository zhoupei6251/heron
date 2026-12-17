package org.dromara.heron.article.image;

import cn.hutool.crypto.digest.DigestUtil;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.intake.source.ApacheNewsTransport;
import org.dromara.heron.domain.visual.VisualProvenance;
import org.dromara.heron.kernel.illustration.IllustrationProvenance;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 图文图源统一入口：搜索结果只是候选，选用时回查原始资料和许可后才下载。
 *
 * <p>各图库的检索与回查在 {@link ImageSourceProvider} 实现里；缓存、请求头、地址闸与下载
 * 共用 {@link ImageSourceHttp}。新增图库只加一个实现和一条图源链，不改写稿与审核流程。
 *
 * <p>图源链按用途分两条：通用链（场景、产品）与知识链（历史、科学、人物、地图）。
 * 链里需要 Key 的源没配 Key 时，启动即失败，不会在运行期静默跳过。
 */
@Slf4j
@Service
public class ArticleImageSources {
    /** 图源检索与授权回查规则版本；变化时必须让 visual.acquire 缓存失效。 */
    public static final String VERSION = "article-image-sources/8";
    /** Pixabay 文档要求检索结果缓存 24 小时；同 query 反复跑不再打上游，也避免高频调用触发风控。 */
    private static final Duration SEARCH_TTL = Duration.ofHours(24);
    /** 上游瞬断/风控失败的短时缓存；到期自动重试，避免一条稿里反复触发 403。 */
    private static final Duration FAILURE_TTL = Duration.ofMinutes(10);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final String USER_AGENT = "heron-article/1.0";
    private static final String SEARCH_CACHE_PREFIX = "heron:article:image-search:";

    private final Map<String, ImageSourceProvider> providers;
    private final String userAgent;
    /** Redis 跨进程/重启共享 24h 检索缓存；不可用时退回进程内缓存，保证单测与无 Redis 场景可用。 */
    private final RedissonClient redisson;
    private final Map<String, CacheEntry> localCache = new ConcurrentHashMap<>();
    /** 只供审核向组包移交原图，普通搜图和下一次审核仍须重新回查许可。 */
    private final Cache<String, VerifiedImage> verified = Caffeine.newBuilder()
        .maximumWeight(64L * 1024 * 1024)
        .weigher((String key, VerifiedImage image) -> Math.max(4096, image.bytes().length))
        .expireAfterWrite(Duration.ofMinutes(30))
        .build();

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
        this.userAgent = userAgent(contact);
        this.redisson = redisson == null ? null : redisson.getIfAvailable();
        var http = new ImageSourceHttp(transport, userAgent);
        var commons = new WikimediaCommons(http);
        var registry = new LinkedHashMap<String, ImageSourceProvider>();
        for (ImageSourceProvider provider : List.of(
            new PixabaySource(http, pixabayKey), new CommonsSource(http, commons),
            new OpenverseSource(http, commons), new PexelsSource(http, pexelsKey))) {
            registry.put(provider.key(), provider);
        }
        this.providers = Map.copyOf(registry);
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

    /**
     * 校验一条图源链；需要 Key 而没配 Key 的源直接拒绝，不静默跳过。
     *
     * @param chain  逗号分隔的有序链
     * @param origin 配置项名，只用于错误信息定位
     * @return 去重后的图源键
     */
    public List<String> requireChain(String chain, String origin) {
        var keys = new LinkedHashSet<String>();
        for (String item : (chain == null ? "" : chain).split(",")) {
            String key = item.strip().toLowerCase(Locale.ROOT);
            if (key.isEmpty()) continue;
            ImageSourceProvider provider = providers.get(key);
            if (provider == null) {
                throw new IllegalArgumentException(origin + " 里有未登记的图源：" + key
                    + "；可用图源=" + providers.keySet());
            }
            if (!provider.configured()) {
                throw new IllegalStateException(origin + " 里的图源 " + key + " 需要 API Key，但当前没有配置");
            }
            keys.add(key);
        }
        if (keys.isEmpty()) throw new IllegalArgumentException(origin + " 不能为空");
        return List.copyOf(keys);
    }

    /** 已登记且可用的图源键，供配置校验与日志。 */
    public Set<String> availableProviders() {
        var keys = new LinkedHashSet<String>();
        providers.forEach((key, provider) -> {
            if (provider.configured()) keys.add(key);
        });
        return Set.copyOf(keys);
    }

    /** 固定图源单页检索；不下载、不接受调用者指定网络地址。 */
    public List<Candidate> search(String provider, String query) {
        if (query == null || query.isBlank() || query.length() > 120 || query.chars().anyMatch(Character::isISOControl)) {
            throw new HeronBusinessException(400, "article_image_input", "图文搜图关键词须为 1–120 字的单行文本");
        }
        ImageSourceProvider source = providers.get(Objects.toString(provider, "").toLowerCase(Locale.ROOT));
        if (source == null) throw new HeronBusinessException(400, "article_image_input", "未登记的图源：" + provider);
        String cacheKey = SEARCH_CACHE_PREFIX + source.key() + ":" + DigestUtil.sha256Hex(query.strip());
        List<Candidate> cached = readSearchCache(cacheKey);
        if (cached != null) {
            log.info("图文搜图命中缓存 provider={} accepted={}", source.key(), cached.size());
            return cached;
        }
        try {
            var results = source.search(query.strip());
            log.info("图文搜图完成 provider={} accepted={}", source.key(), results.size());
            writeSearchCache(cacheKey, results);
            return results;
        } catch (HeronBusinessException e) {
            // 上游瞬断/风控失败短时缓存，避免一条稿里同一 query 反复触发 403；授权与参数类错误不缓存。
            if ("article_image_upstream".equals(e.getCode())) writeFailureCache(cacheKey, e.getMessage());
            throw e;
        }
    }

    /** 按图源 ID 验证授权和文件身份；凭据只发给对应图库的 API，不发给下载主机。 */
    public VerifiedImage load(String provider, String id) {
        ImageSourceProvider source = providers.get(Objects.toString(provider, "").toLowerCase(Locale.ROOT));
        if (source == null) throw new HeronBusinessException(400, "article_image_input", "未登记的图源：" + provider);
        return source.load(id);
    }

    /** 只保留已选中并完成解码校验的图，阶段产物只传递指纹，不携带原图。 */
    public String retain(VerifiedImage image) {
        String sha = image.verificationSha256();
        verified.put(sha, image);
        return sha;
    }

    /** 缓存失效或切换进程后按原 ID 重新核验。回查结果和命中结果都要比对审核证据。 */
    public VerifiedImage loadVerified(String provider, String id, String sha) {
        VerifiedImage image = verified.getIfPresent(sha);
        if (image == null) image = load(provider, id);
        if (!provider.equals(image.provider()) || !id.equals(image.id()) || !sha.equals(image.verificationSha256())) {
            throw new HeronBusinessException(409, "article_image_changed", "审核后的图片、署名或授权凭据已变化，请重新选图审核");
        }
        return image;
    }

    /** 检索缓存：优先 Redis（跨进程、重启不丢、按 Pixabay 文档缓存 24h），Redis 异常时退回进程内。 */
    private List<Candidate> readSearchCache(String key) {
        String json = readCacheJson(key);
        if (json == null) return null;
        try {
            JsonNode node = JSON.readTree(json);
            if (node.isArray()) return candidatesFrom(node);
            if (node.has("error")) throw ImageSourceHttp.upstream(node.path("error").asString(""));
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
        writeCacheJson(key, JSON.createObjectNode().put("error", message == null ? "" : message).toString(), FAILURE_TTL);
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
        ArrayNode array = JSON.createArrayNode();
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

    /** 发布与导出使用的图源显示名；openverse 的实际来源是 Wikimedia Commons。 */
    public static String sourceLabel(String provider) {
        String value = Objects.toString(provider, "").toLowerCase(Locale.ROOT);
        return switch (value) {
            case "pexels" -> "Pexels";
            case "pixabay" -> "Pixabay";
            case "illustration" -> "AI 生成";
            case "programmatic" -> "Heron 程序化绘图";
            default -> "Wikimedia Commons";
        };
    }

    /** 搜索候选；其中的许可仅供选择参考。 */
    public record Candidate(String provider, String id, String title, String creator, String license, URI sourcePage) { }

    /**
     * 来源回查通过并下载的图，进入组装前还要校验真实图片。
     *
     * @param generated 生图溯源；图库检索图或程序化图为 null
     * @param visual    程序化绘图溯源；生图、检索图为 null
     */
    public record VerifiedImage(String provider, String id, String title, String creator, URI creatorUrl, URI sourcePage,
                         URI imageUrl, String license, URI licenseUrl, URI evidence, String credit, String mediaType,
                         byte[] bytes, IllustrationProvenance generated, Instant retrievedAt,
                         VisualProvenance visual) {
        public VerifiedImage(String provider, String id, String title, String creator, URI creatorUrl, URI sourcePage,
                             URI imageUrl, String license, URI licenseUrl, URI evidence, String credit,
                             String mediaType, byte[] bytes, IllustrationProvenance generated, Instant retrievedAt) {
            this(provider, id, title, creator, creatorUrl, sourcePage, imageUrl, license, licenseUrl, evidence,
                credit, mediaType, bytes, generated, retrievedAt, null);
        }

        public VerifiedImage(String provider, String id, String title, String creator, URI creatorUrl, URI sourcePage,
                             URI imageUrl, String license, URI licenseUrl, URI evidence, String credit,
                             String mediaType, byte[] bytes, IllustrationProvenance generated) {
            this(provider, id, title, creator, creatorUrl, sourcePage, imageUrl, license, licenseUrl, evidence,
                credit, mediaType, bytes, generated, Instant.now(), null);
        }

        /** 使用稳定的来源页、许可凭据与原图摘要；临时 CDN 下载链接和回查时间不参与比对。 */
        public String verificationSha256() {
            Object[] payload = visual == null
                ? new Object[] {provider, id, title, creator, creatorUrl, sourcePage, license, licenseUrl, evidence,
                    credit, mediaType, DigestUtil.sha256Hex(bytes), generated}
                : new Object[] {provider, id, title, creator, creatorUrl, sourcePage, license, licenseUrl, evidence,
                    credit, mediaType, DigestUtil.sha256Hex(bytes), generated, visual};
            return DigestUtil.sha256Hex(JSON.writeValueAsBytes(payload));
        }

        /** 图库检索图构造器：不带生成与程序化溯源。 */
        public VerifiedImage(String provider, String id, String title, String creator, URI creatorUrl, URI sourcePage,
                             URI imageUrl, String license, URI licenseUrl, URI evidence, String credit,
                             String mediaType, byte[] bytes) {
            this(provider, id, title, creator, creatorUrl, sourcePage, imageUrl, license, licenseUrl, evidence,
                credit, mediaType, bytes, null, Instant.now(), null);
        }
    }
}
