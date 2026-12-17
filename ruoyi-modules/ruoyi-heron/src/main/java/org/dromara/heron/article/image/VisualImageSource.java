package org.dromara.heron.article.image;

import cn.hutool.crypto.digest.DigestUtil;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.visual.VisualProvenance;
import org.dromara.heron.domain.visual.VisualRenderResult;
import org.dromara.heron.domain.visual.VisualSpec;
import org.dromara.heron.kernel.visual.VisualGate;
import org.dromara.heron.kernel.visual.VisualRenderer;
import org.dromara.heron.kernel.visual.VisualSpecs;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 图文程序化绘图源：调共享 {@link VisualRenderer} 产出 PNG/SVG/溯源，过 {@link VisualGate} 后
 * 以 {@code programmatic} 候选进入既有选图、去重、审计与冻结包链。
 *
 * <p>渲染结果按 PNG 摘要缓存（Redis 可用时跨进程共享，否则退回进程内）；未装配渲染器时
 * 以具名 {@code visual_render_failed} 拒绝，由 {@code ArticleVisuals} 按路由回退或失败。</p>
 */
@Slf4j
@Service
public class VisualImageSource {

    /** 程序化产物在候选、冻结包与溯源里的 provider 键。 */
    public static final String PROVIDER = "programmatic";
    /** 渲染源适配版本；变化时让 visual.acquire 阶段缓存失效。 */
    public static final String VERSION = "article-visual-source/1";
    private static final Duration RESULT_TTL = Duration.ofHours(24);
    private static final String RESULT_PREFIX = "heron:article:visual:image:";
    private static final String URN_PREFIX = "urn:heron:visual:";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final VisualRenderer renderer;
    private final RedissonClient redisson;
    /** 进程内结果缓存：Redis 缺省/测试注入渲染器时跨实例共享同一进程产物。 */
    private static final Map<String, LocalResult> LOCAL_RESULTS = new ConcurrentHashMap<>();

    /** Spring 装配入口：渲染器与 Redis 都可缺省，缺省时按进程内结果工作或按无渲染器拒绝。 */
    @Autowired
    public VisualImageSource(ObjectProvider<VisualRenderer> renderer, ObjectProvider<RedissonClient> redisson) {
        this(renderer == null ? null : renderer.getIfAvailable(), redisson == null ? null : redisson.getIfAvailable());
    }

    public VisualImageSource(VisualRenderer renderer) {
        this(renderer, null);
    }

    /** 单测与脚本直连构造：可传入 null Redis，使用进程内结果缓存。 */
    public VisualImageSource(VisualRenderer renderer, RedissonClient redisson) {
        this.renderer = renderer;
        this.redisson = redisson;
        log.info("图文程序化绘图源初始化 version={} renderer={} redis={}",
            VERSION, renderer == null ? "missing" : renderer.getClass().getSimpleName(), redisson != null);
    }

    /** 渲染器是否已装配；未装配时代码路线会具名失败。 */
    public boolean available() {
        return renderer != null;
    }

    /**
     * 按规范渲染一张程序化图并通过统一质量闸。
     *
     * @param spec         共享视觉规格（已含 kind/theme/data/seed）
     * @param numbersByRef 每个 ref 允许的数字字符串；不存在的 ref 返回 null
     * @param origin       定位信息（如「第 3 段」），只进日志与错误文案
     * @return 已通过质量闸的渲染产物
     * @throws HeronBusinessException {@code visual_spec_invalid}、{@code visual_gate_failed}
     *                                （409）或 {@code visual_render_failed}（503）
     */
    public GeneratedVisual render(VisualSpec spec, Function<String, Set<String>> numbersByRef, String origin) {
        if (renderer == null) {
            log.warn("程序化绘图渲染器未装配 origin={} kind={} reason=visual_renderer_unavailable",
                origin, spec == null ? "" : spec.kind());
            throw new HeronBusinessException(503, "visual_render_failed",
                "程序化绘图渲染器未装配（visual_render_failed）：" + origin);
        }
        VisualSpecs.validate(spec);
        Path workDir = null;
        VisualRenderResult result;
        try {
            workDir = Files.createTempDirectory("heron-visual-");
            result = renderer.render(spec, workDir);
        } catch (IOException e) {
            log.warn("程序化绘图工作目录创建失败 origin={} kind={} reason={}", origin, spec.kind(), e.getMessage());
            throw new HeronBusinessException(503, "visual_render_failed",
                "程序化绘图工作目录创建失败（visual_render_failed）：" + e.getMessage(), e);
        } finally {
            deleteQuietly(workDir);
        }
        if (result == null || result.png() == null || result.png().length == 0 || result.provenance() == null) {
            log.warn("程序化绘图产物缺失 origin={} kind={} reason=visual_render_failed", origin, spec.kind());
            throw new HeronBusinessException(503, "visual_render_failed",
                "程序化绘图未返回完整 PNG/溯源（visual_render_failed）：" + origin);
        }
        VisualGate.Result gate = VisualGate.check(spec, result, numbersByRef);
        if (!gate.pass()) {
            String findings = gate.findings() == null || gate.findings().isEmpty()
                ? "未给出具体原因" : String.join("；", gate.findings());
            log.warn("程序化绘图未过质量闸 origin={} kind={} theme={} template={} refs={} findings={}",
                origin, spec.kind(), spec.theme(), result.provenance().template(), result.provenance().refs(),
                findings);
            throw new HeronBusinessException(409, "visual_gate_failed",
                "程序化绘图质量闸未过（visual_gate_failed）" + origin + "："
                    + detail(spec, result.provenance()) + "；" + findings);
        }
        String id = DigestUtil.sha256Hex(result.png());
        String title = spec.title() == null || spec.title().isBlank() ? "程序化示意图" : spec.title().strip();
        StoredResult stored = new StoredResult(id, title, result.png(), result.width(), result.height(),
            result.provenance(), result.svg());
        storeResult(stored);
        log.info("程序化绘图完成 origin={} id={} kind={} theme={} template={} rendererVersion={} specHash={} seed={} "
                + "refs={} size={}x{} route=code",
            origin, id, spec.kind(), spec.theme(), result.provenance().template(),
            result.provenance().rendererVersion(), result.provenance().specHash(), result.provenance().seed(),
            result.provenance().refs(), result.width(), result.height());
        return stored.toGenerated();
    }

    private static String detail(VisualSpec spec, VisualProvenance provenance) {
        return "kind=" + spec.kind() + " theme=" + spec.theme() + " template=" + provenance.template()
            + " specHash=" + provenance.specHash() + " refs=" + provenance.refs();
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null) return;
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // 临时渲染目录清理失败不影响已产出的 PNG 字节。
                }
            });
        } catch (IOException ignored) {
            // 同上：清理失败只留下临时目录，不掩盖渲染结果或原始错误。
        }
    }

    /** 把渲染结果包装成图源候选，provider 固定为 {@code programmatic}。 */
    public ArticleImageSources.Candidate candidate(GeneratedVisual generated) {
        return new ArticleImageSources.Candidate(PROVIDER, generated.id(), generated.title(), "Heron", "OWNED",
            sourcePage(generated.id()));
    }

    /** 按结果 id 取回程序化图及其溯源，供选图核验、组包与预览使用。 */
    public ArticleImageSources.VerifiedImage load(String id) {
        StoredResult stored = readStored(id);
        if (stored == null) {
            throw new HeronBusinessException(404, "visual_result_missing", "程序化绘图结果不存在或已过期：" + id);
        }
        URI page = sourcePage(id);
        URI license = URI.create(URN_PREFIX + "license:owned");
        return new ArticleImageSources.VerifiedImage(PROVIDER, id, stored.title(), "Heron", null, page, page,
            "OWNED", license, page, "Heron 程序化绘图", "image/png", stored.png(), null, Instant.now(),
            stored.provenance());
    }

    public static URI sourcePage(String id) {
        return URI.create(URN_PREFIX + id);
    }

    private void storeResult(StoredResult stored) {
        String json = serialize(stored);
        LOCAL_RESULTS.put(stored.id(), new LocalResult(json, Instant.now().plus(RESULT_TTL)));
        if (redisson == null) return;
        try {
            redisson.getBucket(RESULT_PREFIX + stored.id()).set(json, RESULT_TTL);
        } catch (RuntimeException e) {
            log.warn("程序化绘图结果写入 Redis 失败，仅保留进程内缓存 id={} reason={}", stored.id(), e.getMessage());
        }
    }

    private StoredResult readStored(String id) {
        String json = null;
        LocalResult local = LOCAL_RESULTS.get(id);
        if (local != null) {
            if (local.expiresAt().isAfter(Instant.now())) json = local.json();
            else LOCAL_RESULTS.remove(id);
        }
        if (json == null && redisson != null) {
            try {
                RBucket<String> bucket = redisson.getBucket(RESULT_PREFIX + id);
                json = bucket.get();
            } catch (RuntimeException e) {
                log.warn("程序化绘图结果读取 Redis 失败，回退进程内缓存 id={} reason={}", id, e.getMessage());
            }
        }
        if (json == null) return null;
        try {
            return deserialize(json, id);
        } catch (RuntimeException e) {
            log.warn("程序化绘图结果缓存损坏，忽略 id={} reason={}", id, e.getMessage());
            return null;
        }
    }

    private static String serialize(StoredResult stored) {
        ObjectNode root = JSON.createObjectNode();
        root.put("id", stored.id()).put("title", stored.title())
            .put("png", Base64.getEncoder().encodeToString(stored.png()))
            .put("width", stored.width()).put("height", stored.height());
        if (stored.svg() != null) root.put("svg", stored.svg());
        VisualProvenance provenance = stored.provenance();
        ObjectNode prov = root.putObject("provenance");
        prov.put("provider", provenance.provider()).put("kind", provenance.kind())
            .put("template", provenance.template()).put("rendererVersion", provenance.rendererVersion())
            .put("theme", provenance.theme()).put("specHash", provenance.specHash()).put("seed", provenance.seed());
        ArrayNode refs = prov.putArray("refs");
        if (provenance.refs() != null) provenance.refs().forEach(refs::add);
        return root.toString();
    }

    private static StoredResult deserialize(String json, String expectedId) {
        JsonNode root = JSON.readTree(json);
        String id = root.path("id").asString("");
        if (!expectedId.equals(id)) {
            throw new IllegalArgumentException("缓存 id 不一致：" + id);
        }
        byte[] png = Base64.getDecoder().decode(root.path("png").asString(""));
        JsonNode prov = root.path("provenance");
        List<String> refs = new ArrayList<>();
        for (JsonNode ref : prov.path("refs")) refs.add(ref.asString(""));
        VisualProvenance provenance = new VisualProvenance(prov.path("provider").asString(""),
            prov.path("kind").asString(""), prov.path("template").asString(""),
            prov.path("rendererVersion").asString(""), prov.path("theme").asString(""),
            prov.path("specHash").asString(""), prov.path("seed").asLong(), List.copyOf(refs));
        String svg = root.has("svg") ? root.path("svg").asString("") : null;
        return new StoredResult(id, root.path("title").asString(""), png, root.path("width").asInt(0),
            root.path("height").asInt(0), provenance, svg);
    }

    /**
     * 一次成功渲染的程序化视觉：PNG/SVG、尺寸与共享溯源。
     *
     * @param id         产物 id（PNG 的 SHA-256）
     * @param title      展示标题
     * @param png        渲染 PNG 字节
     * @param svg        对应 SVG 源（仅内存/缓存保留）
     * @param width      实际宽
     * @param height     实际高
     * @param provenance 共享程序化溯源
     */
    public record GeneratedVisual(String id, String title, byte[] png, String svg, int width, int height,
                                  VisualProvenance provenance) {
    }

    private record StoredResult(String id, String title, byte[] png, int width, int height,
                                VisualProvenance provenance, String svg) {
        GeneratedVisual toGenerated() {
            return new GeneratedVisual(id, title, png, svg, width, height, provenance);
        }
    }

    private record LocalResult(String json, Instant expiresAt) { }
}
