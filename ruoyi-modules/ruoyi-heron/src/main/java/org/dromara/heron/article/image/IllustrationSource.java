package org.dromara.heron.article.image;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.config.properties.ArticleAutoProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.kernel.illustration.IllustrationBrief;
import org.dromara.heron.kernel.illustration.IllustrationProvenance;
import org.dromara.heron.kernel.illustration.StyleCard;
import org.dromara.heron.kernel.illustration.canvas.CanvasComposer;
import org.dromara.heron.kernel.illustration.gate.IllustrationGate;
import org.dromara.heron.kernel.illustration.gate.IllustrationGate.GateReport;
import org.dromara.heron.kernel.illustration.gate.IllustrationGate.GateResult;
import org.dromara.heron.kernel.illustration.model.IllustrationModelSpec;
import org.dromara.heron.kernel.illustration.model.ImageModelGateway;
import org.dromara.heron.kernel.illustration.model.ImageModelResult;
import org.dromara.heron.kernel.illustration.model.ModelRegistry;
import org.dromara.heron.kernel.illustration.prompt.IllustrationPromptBuilder;
import org.dromara.heron.kernel.illustration.style.StyleCardRegistry;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 文章线 AI 插画生成链：与 {@link ImageSourceProvider} 检索链平行，只处理 {@code image_role=concept}。
 *
 * <p>一次生成串起：风格卡 → 提示词（按模型族选片段，要求画面无文字）→ 模型链每次生成
 * {@code illustrationCandidates} 张不同 seed 的候选 → 每张过 {@link IllustrationGate} 机检
 * （不过则换 seed 重试 {@code illustrationRetries} 次）→ 选定首张通过的候选交给
 * {@link CanvasComposer} 合成 16:9 白底画布、叠加标注与「AI生成」标识 → 写入带溯源的结果缓存，
 * 供审核与组包按 {@code illustration:<id>} 再次读取。</p>
 *
 * <p>失败不静默：模型缺凭据/未配置、闸不过、网关异常、预算超限都抛出带定位信息的
 * {@link HeronBusinessException} 并记 WARN 日志，由 {@code ArticleVisuals} 降级到检索链。</p>
 */
@Slf4j
@Service
public class IllustrationSource {

    /** 生成图在发布包与候选里的 provider 键。 */
    public static final String PROVIDER = "illustration";
    /** 生成链实现版本；进入 visual 阶段缓存键与日志定位。 */
    public static final String VERSION = "article-illustration/1";
    private static final Duration RESULT_TTL = Duration.ofHours(24);
    private static final String RESULT_PREFIX = "heron:article:illustration:image:";
    private static final String DAILY_PREFIX = "heron:article:illustration:neurons:";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String URN_PREFIX = "urn:heron:illustration:";

    private final StyleCardRegistry styles;
    private final ModelRegistry models;
    private final ImageModelGateway gateway;
    private final IllustrationPromptBuilder prompts;
    private final IllustrationGate gate;
    private final CanvasComposer composer;
    private final ArticleAutoProperties policy;
    /** Redis 跨进程/重启共享生成结果与每日额度；不可用时退回进程内，保证单测与无 Redis 场景可用。 */
    private final RedissonClient redisson;
    private final Map<String, LocalResult> localResults = new ConcurrentHashMap<>();
    private final Map<String, String> generatedByBrief = new ConcurrentHashMap<>();
    private final Map<String, LocalSpend> localDailySpend = new ConcurrentHashMap<>();

    /**
     * Spring 装配入口。
     *
     * @param styles   风格卡注册表
     * @param models   插画模型注册表
     * @param gateway  图片模型网关
     * @param prompts  提示词组装器
     * @param gate     机检硬闸
     * @param composer 画布合成与标注叠加
     * @param policy   自动线配置（开关、风格卡、模型链、候选数、每日额度）
     * @param redisson Redis 客户端，可缺省
     */
    @Autowired
    public IllustrationSource(StyleCardRegistry styles, ModelRegistry models, ImageModelGateway gateway,
                              IllustrationPromptBuilder prompts, IllustrationGate gate, CanvasComposer composer,
                              ArticleAutoProperties policy, ObjectProvider<RedissonClient> redisson) {
        this(styles, models, gateway, prompts, gate, composer, policy, redisson == null ? null : redisson.getIfAvailable());
    }

    /** 单测与脚本直连构造：可传入 null Redis，使用进程内结果与额度存储。 */
    public IllustrationSource(StyleCardRegistry styles, ModelRegistry models, ImageModelGateway gateway,
                              IllustrationPromptBuilder prompts, IllustrationGate gate, CanvasComposer composer,
                              ArticleAutoProperties policy, RedissonClient redisson) {
        this.styles = styles;
        this.models = models;
        this.gateway = gateway;
        this.prompts = prompts;
        this.gate = gate;
        this.composer = composer;
        this.policy = policy;
        this.redisson = redisson;
        log.info("插画生成链初始化 version={} enabled={} styleCard={} models={} candidates={} retries={} dailyNeurons={}",
            VERSION, policy.isIllustrationEnabled(), policy.getIllustrationStyleCard(), policy.getIllustrationModels(),
            policy.getIllustrationCandidates(), policy.getIllustrationRetries(), policy.getIllustrationDailyNeurons());
    }

    /** 生成链是否开启。 */
    public boolean enabled() {
        return policy.isIllustrationEnabled();
    }

    /**
     * 为一次文章配图打开每篇预算：上限 = concept 段数 × 候选数 × (1 + 重试次数)。
     *
     * @param conceptCount 本文带 image_query 的 concept 段数
     * @return 该篇累计消耗计数的预算句柄
     */
    public ArticleBudget openBudget(int conceptCount) {
        int candidates = Math.max(1, policy.getIllustrationCandidates());
        int retries = Math.max(0, policy.getIllustrationRetries());
        int maxCalls = Math.max(0, conceptCount) * candidates * (1 + retries);
        log.info("插画每篇预算 concept={} candidates={} retries={} maxCalls={}（concept×候选×(1+重试)）",
            conceptCount, candidates, retries, maxCalls);
        return new ArticleBudget(conceptCount, candidates, retries, maxCalls);
    }

    /**
     * 生成一张 concept 插画。
     *
     * @param brief   冻结的插画简报
     * @param origin  段落定位文本，如「第 3 段」，用于日志与错误定位
     * @param budget  每篇预算；null 时按单个 concept 段打开
     * @return 合成后的 16:9 PNG 与溯源
     * @throws HeronBusinessException 关闭（{@code illustration_disabled}）、
     *         预算超限（{@code illustration_budget_exceeded}）、模型链失败（{@code illustration_model_failed}）、
     *         机检不过（{@code illustration_gate_failed}）或输入配置错误
     */
    public GeneratedIllustration generate(IllustrationBrief brief, String origin, ArticleBudget budget) {
        if (!policy.isIllustrationEnabled()) {
            throw new HeronBusinessException(409, "illustration_disabled", "插画生成已关闭 illustration-enabled=false");
        }
        if (brief == null) {
            throw new HeronBusinessException(400, "article_image_input", "插画简报为空：" + origin);
        }
        ArticleBudget effectiveBudget = budget == null ? openBudget(1) : budget;
        String styleCardId = brief.styleCard() == null || brief.styleCard().isBlank()
            ? Objects.toString(policy.getIllustrationStyleCard(), "").strip() : brief.styleCard().strip();
        if (styleCardId.isEmpty()) {
            throw new HeronBusinessException(409, "illustration_config_invalid", "未配置默认插画风格卡：" + origin);
        }
        StyleCard card = styles.require(styleCardId);
        String memoKey = memoKey(card.id(), brief, policy.getIllustrationModels(), effectiveBudget);
        String cachedId = generatedByBrief.get(memoKey);
        if (cachedId != null) {
            StoredResult cached = readStored(cachedId);
            if (cached != null) {
                log.info("插画命中同篇结果缓存 origin={} id={} styleCard={}@{}", origin, cachedId, card.id(), card.version());
                return cached.toGenerated();
            }
        }
        int candidates = effectiveBudget.candidates();
        int retries = effectiveBudget.retries();
        long baseSeed = brief.seed() == null ? stableSeed(brief) : brief.seed();
        List<PassedCandidate> passed = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        for (int candidate = 0; candidate < candidates; candidate++) {
            try {
                CandidateOutcome outcome = runCandidate(card, brief, origin, effectiveBudget, baseSeed, candidate, retries,
                    failures);
                if (outcome != null) passed.add(outcome.passed());
            } catch (HeronBusinessException e) {
                if (!passed.isEmpty()) {
                    log.warn("插画后续候选生成失败，使用已通过候选降级完成 origin={} candidate={} reason={}",
                        origin, candidate + 1, e.getMessage());
                    break;
                }
                throw e;
            }
        }
        if (passed.isEmpty()) {
            throw new HeronBusinessException(409, "illustration_gate_failed",
                "插画机检闸拒绝（" + origin + " 风格卡=" + card.id() + "@" + card.version() + "）："
                    + String.join("；", failures));
        }
        PassedCandidate chosen = passed.getFirst();
        CanvasComposer.ComposedImage composed = composer.compose(chosen.call().result().image(), brief.labels(), card, true);
        IllustrationProvenance provenance = new IllustrationProvenance(chosen.call().modelId(), chosen.call().vendor(),
            card.id(), card.version(), chosen.call().prompt(), chosen.seed(), Instant.now().toString());
        String id = DigestUtil.sha256Hex(composed.png());
        StoredResult stored = new StoredResult(id, title(brief), composed.png(), composed.width(), composed.height(),
            brief.labels(), provenance);
        storeResult(stored);
        generatedByBrief.put(memoKey, id);
        log.info("插画生成完成 origin={} id={} provider={} model={} styleCard={}@{} seed={} size={}x{} placements={}",
            origin, id, PROVIDER, provenance.modelId(), card.id(), card.version(), provenance.seed(),
            composed.width(), composed.height(), composed.placements().size());
        return stored.toGenerated();
    }

    /** 便捷重载：按单个 concept 段打开预算。 */
    public GeneratedIllustration generate(IllustrationBrief brief, String origin) {
        return generate(brief, origin, openBudget(1));
    }

    /** 记录一次候选链结果；没有候选通过返回 null。 */
    private CandidateOutcome runCandidate(StyleCard card, IllustrationBrief brief, String origin, ArticleBudget budget,
                                          long baseSeed, int candidate, int retries, List<String> failures) {
        for (int attempt = 0; attempt <= retries; attempt++) {
            long seed = seedFor(baseSeed, candidate, attempt);
            ModelCall call = generateWithChain(card, brief, seed, origin, budget);
            GateReport report = gate.check(call.result().image(), card);
            if (report.passed()) {
                log.info("插画候选通过机检闸 origin={} card={}@{} model={} seed={} candidate={} attempt={}",
                    origin, card.id(), card.version(), call.modelId(), seed, candidate + 1, attempt + 1);
                return new CandidateOutcome(new PassedCandidate(call, seed));
            }
            String failed = failedGates(report);
            failures.add("candidate=" + (candidate + 1) + " attempt=" + (attempt + 1) + " seed=" + seed
                + " model=" + call.modelId() + " => " + failed);
            log.warn("插画候选未过机检闸 origin={} card={}@{} model={} seed={} candidate={} attempt={} failedGates={}",
                origin, card.id(), card.version(), call.modelId(), seed, candidate + 1, attempt + 1, failed);
        }
        return null;
    }

    /** 按模型链生成一张原图；链上每个模型失败都记录并继续下一个。 */
    private ModelCall generateWithChain(StyleCard card, IllustrationBrief brief, long seed, String origin,
                                        ArticleBudget budget) {
        List<String> chain = chainIds();
        RuntimeException last = null;
        for (String modelId : chain) {
            IllustrationModelSpec spec;
            try {
                spec = models.require(modelId);
            } catch (RuntimeException e) {
                last = e;
                log.warn("插画模型不可用，跳过 origin={} modelId={} reason={}", origin, modelId, e.getMessage());
                continue;
            }
            if (!spec.enabled()) {
                last = new IllegalStateException("插画模型未启用：" + modelId);
                log.warn("插画模型未启用，跳过 origin={} modelId={}", origin, modelId);
                continue;
            }
            if (spec.capabilities() == null || !spec.capabilities().textToImage()) {
                last = new IllegalStateException("插画模型不支持文生图：" + modelId);
                log.warn("插画模型不支持文生图，跳过 origin={} modelId={}", origin, modelId);
                continue;
            }
            String family = modelFamily(modelId, policy.getIllustrationModelFamily());
            String prompt = prompts.build(card, brief, family);
            double cost = spec.cost() == null ? 0.0 : spec.cost().amount();
            checkDailyBudget(cost, modelId, origin);
            budget.consume(origin, modelId);
            try {
                ImageModelResult result = gateway.generate(modelId, prompt, seed);
                recordDailySpend(cost);
                return new ModelCall(modelId, spec.vendor(), prompt, seed, result);
            } catch (RuntimeException e) {
                last = e;
                log.warn("插画模型调用失败，尝试链上下一个 origin={} modelId={} reason={}",
                    origin, modelId, e.getMessage());
            }
        }
        throw new HeronBusinessException(503, "illustration_model_failed",
            "插画生成失败（" + origin + "）：模型链 " + chain + " 全部不可用："
                + (last == null ? "无可用模型" : last.getMessage()), last);
    }

    private List<String> chainIds() {
        String chain = Objects.toString(policy.getIllustrationModels(), "");
        List<String> ids = new ArrayList<>();
        for (String item : chain.split(",")) {
            String id = item.strip().toLowerCase(Locale.ROOT);
            if (!id.isEmpty() && !ids.contains(id)) ids.add(id);
        }
        if (ids.isEmpty()) {
            throw new HeronBusinessException(409, "illustration_config_invalid", "插画模型链为空（illustration-models）");
        }
        return ids;
    }

    /**
     * 模型族：modelId 含 flux 时用 flux 片段，否则取配置值，默认 default。
     *
     * @param modelId    注册表模型 id
     * @param configured 配置的模型族
     * @return 风格卡提示词片段键
     */
    static String modelFamily(String modelId, String configured) {
        String id = Objects.toString(modelId, "").toLowerCase(Locale.ROOT);
        if (id.contains("flux")) return "flux";
        String family = Objects.toString(configured, "").strip();
        return family.isEmpty() ? "default" : family;
    }

    /** 候选 seed：基础 seed + 候选序号 + 重试偏移，保证候选与重试彼此不同。 */
    static long seedFor(long baseSeed, int candidate, int attempt) {
        return baseSeed + candidate + 1000L * attempt;
    }

    /** 简报没有显式 seed 时按内容取稳定正整数，便于复现与溯源。 */
    static long stableSeed(IllustrationBrief brief) {
        String key = brief.styleCard() + "|" + brief.anchor() + "|" + brief.structureType() + "|" + brief.metaphor()
            + "|" + brief.elements() + "|" + brief.labels();
        return Integer.toUnsignedLong(key.hashCode());
    }

    private String memoKey(String cardId, IllustrationBrief brief, String chain, ArticleBudget budget) {
        return cardId + "|" + chain + "|" + budget.candidates() + "|" + brief.styleCard() + "|" + brief.anchor() + "|"
            + brief.structureType() + "|" + brief.metaphor() + "|" + brief.elements() + "|" + brief.labels() + "|"
            + brief.seed();
    }

    private static String title(IllustrationBrief brief) {
        String anchor = brief.anchor() == null ? "" : brief.anchor().strip();
        return anchor.isEmpty() ? "AI 生成示意图" : anchor;
    }

    private static String failedGates(GateReport report) {
        List<String> failed = new ArrayList<>();
        for (GateResult result : report.results()) {
            if (!result.passed()) failed.add(result.name() + "(" + result.detail() + ")");
        }
        return failed.isEmpty() ? "未知闸失败" : String.join(", ", failed);
    }

    private void checkDailyBudget(double cost, String modelId, String origin) {
        double limit = policy.getIllustrationDailyNeurons();
        if (limit <= 0 || cost <= 0) return;
        String key = DAILY_PREFIX + LocalDate.now(ZoneOffset.UTC);
        double spent = readDailySpend(key);
        if (spent + cost > limit) {
            log.warn("插画每日额度超限，转检索链 origin={} modelId={} spent={} cost={} limit={} key={}",
                origin, modelId, spent, cost, limit, key);
            throw new HeronBusinessException(429, "illustration_budget_exceeded",
                "插画每日额度超限：已用 " + spent + " + 本次 " + cost + " 超过上限 " + limit + " neurons（origin=" + origin + "）");
        }
    }

    private double readDailySpend(String key) {
        try {
            if (redisson != null) {
                RBucket<String> bucket = redisson.getBucket(key);
                String value = bucket.get();
                if (value != null && !value.isBlank()) {
                    return Double.parseDouble(value);
                }
            }
        } catch (RuntimeException e) {
            log.warn("插画每日额度读取失败，回退进程内计数 key={} reason={}", key, e.getMessage());
        }
        LocalSpend entry = localDailySpend.get(key);
        return entry != null && entry.expiresAt().isAfter(Instant.now()) ? entry.spent() : 0.0;
    }

    private void recordDailySpend(double cost) {
        if (cost <= 0) return;
        String key = DAILY_PREFIX + LocalDate.now(ZoneOffset.UTC);
        double updated;
        Instant expiresAt = LocalDate.now(ZoneOffset.UTC).plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant()
            .plus(Duration.ofHours(1));
        try {
            if (redisson != null) {
                RBucket<String> bucket = redisson.getBucket(key);
                String current = bucket.get();
                double base = current == null || current.isBlank() ? 0.0 : Double.parseDouble(current);
                updated = base + cost;
                Duration ttl = Duration.between(Instant.now(), expiresAt);
                if (ttl.isNegative() || ttl.isZero()) ttl = Duration.ofHours(1);
                bucket.set(Double.toString(updated), ttl);
                localDailySpend.put(key, new LocalSpend(updated, expiresAt));
                return;
            }
        } catch (RuntimeException e) {
            log.warn("插画每日额度写入失败，回退进程内计数 key={} reason={}", key, e.getMessage());
        }
        LocalSpend current = localDailySpend.get(key);
        double base = current != null && current.expiresAt().isAfter(Instant.now()) ? current.spent() : 0.0;
        updated = base + cost;
        localDailySpend.put(key, new LocalSpend(updated, expiresAt));
    }

    /**
     * 按生成结果 id 取回已合成插画，供审核选图与组包使用。
     *
     * @param id 生成结果 id
     * @return 带溯源信息的生成图
     * @throws HeronBusinessException 404 {@code illustration_result_missing} 结果不存在或已过期
     */
    public ArticleImageSources.VerifiedImage load(String id) {
        StoredResult stored = readStored(id);
        if (stored == null) {
            throw new HeronBusinessException(404, "illustration_result_missing", "生成的插画结果不存在或已过期：" + id);
        }
        URI page = sourcePage(id);
        URI license = URI.create(URN_PREFIX + "license:generated");
        return new ArticleImageSources.VerifiedImage(PROVIDER, id, stored.title(), "AI", null, page, page,
            "GENERATED", license, page, "AI 生成", "image/png", stored.png(), stored.provenance());
    }

    /** 把生成结果包装成图库候选，provider 固定为 {@code illustration}。 */
    public ArticleImageSources.Candidate candidate(GeneratedIllustration generated) {
        return new ArticleImageSources.Candidate(PROVIDER, generated.id(), generated.title(), "AI", "GENERATED",
            sourcePage(generated.id()));
    }

    /** 生成图的溯源页 URI；非网络地址，仅用于发布包与预览展示字段。 */
    public static URI sourcePage(String id) {
        return URI.create(URN_PREFIX + id);
    }

    private void storeResult(StoredResult stored) {
        localResults.put(stored.id(), new LocalResult(serialize(stored), Instant.now().plus(RESULT_TTL)));
        if (redisson == null) return;
        try {
            redisson.getBucket(RESULT_PREFIX + stored.id()).set(serialize(stored), RESULT_TTL);
        } catch (RuntimeException e) {
            log.warn("插画结果写入 Redis 失败，仅保留进程内缓存 id={} reason={}", stored.id(), e.getMessage());
        }
    }

    private StoredResult readStored(String id) {
        String json = null;
        LocalResult local = localResults.get(id);
        if (local != null) {
            if (local.expiresAt().isAfter(Instant.now())) {
                json = local.json();
            } else {
                localResults.remove(id);
            }
        }
        if (json == null && redisson != null) {
            try {
                RBucket<String> bucket = redisson.getBucket(RESULT_PREFIX + id);
                json = bucket.get();
            } catch (RuntimeException e) {
                log.warn("插画结果读取 Redis 失败，回退进程内缓存 id={} reason={}", id, e.getMessage());
            }
        }
        if (json == null) return null;
        try {
            return deserialize(json, id);
        } catch (RuntimeException e) {
            log.warn("插画结果缓存损坏，忽略 id={} reason={}", id, e.getMessage());
            return null;
        }
    }

    private static String serialize(StoredResult stored) {
        ObjectNode root = JSON.createObjectNode();
        root.put("id", stored.id()).put("title", stored.title())
            .put("png", Base64.getEncoder().encodeToString(stored.png()))
            .put("width", stored.width()).put("height", stored.height());
        ArrayNode labels = root.putArray("labels");
        stored.labels().forEach(labels::add);
        IllustrationProvenance provenance = stored.provenance();
        ObjectNode prov = root.putObject("provenance");
        prov.put("model_id", provenance.modelId()).put("vendor", provenance.vendor())
            .put("style_card", provenance.styleCard()).put("style_card_version", provenance.styleCardVersion())
            .put("prompt", provenance.prompt());
        if (provenance.seed() == null) prov.putNull("seed");
        else prov.put("seed", provenance.seed());
        prov.put("generated_at", provenance.generatedAt());
        return root.toString();
    }

    private static StoredResult deserialize(String json, String expectedId) {
        JsonNode root;
        try {
            root = JSON.readTree(json);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("JSON 无法解析", e);
        }
        String id = root.path("id").asString("");
        if (!expectedId.equals(id)) {
            throw new IllegalArgumentException("缓存 id 不一致：" + id);
        }
        byte[] png = Base64.getDecoder().decode(root.path("png").asString(""));
        List<String> labels = new ArrayList<>();
        for (JsonNode label : root.path("labels")) labels.add(label.asString(""));
        JsonNode prov = root.path("provenance");
        JsonNode seedNode = prov.path("seed");
        Long seed = seedNode.isIntegralNumber() ? seedNode.asLong() : null;
        IllustrationProvenance provenance = new IllustrationProvenance(
            prov.path("model_id").asString(""), prov.path("vendor").asString(""),
            prov.path("style_card").asString(""), prov.path("style_card_version").asString(""),
            prov.path("prompt").asString(""), seed, prov.path("generated_at").asString(""));
        return new StoredResult(id, root.path("title").asString(""), png,
            root.path("width").asInt(0), root.path("height").asInt(0), List.copyOf(labels), provenance);
    }

    /**
     * 每篇插画预算句柄：记录已发起的模型调用次数，超过 concept 段数 × 候选 × (1+重试) 即拒绝。
     */
    public static final class ArticleBudget {
        private final int conceptCount;
        private final int candidates;
        private final int retries;
        private final int maxCalls;
        private int calls;

        ArticleBudget(int conceptCount, int candidates, int retries, int maxCalls) {
            this.conceptCount = conceptCount;
            this.candidates = candidates;
            this.retries = retries;
            this.maxCalls = maxCalls;
        }

        /** 消耗一次模型调用额度；超限抛 {@code illustration_budget_exceeded}。 */
        synchronized void consume(String origin, String modelId) {
            if (calls >= maxCalls) {
                throw new HeronBusinessException(409, "illustration_budget_exceeded",
                    "插画每篇生成上限超限：concept=" + conceptCount + " 候选=" + candidates + " 重试=" + retries
                        + " maxCalls=" + maxCalls + " origin=" + origin + " modelId=" + modelId);
            }
            calls++;
            log.info("插画每篇预算消耗 origin={} modelId={} calls={}/{}", origin, modelId, calls, maxCalls);
        }

        /** 每篇允许的模型调用上限。 */
        public int maxCalls() {
            return maxCalls;
        }

        /** 已消耗的模型调用次数。 */
        public int used() {
            return calls;
        }

        public int conceptCount() {
            return conceptCount;
        }

        public int candidates() {
            return candidates;
        }

        public int retries() {
            return retries;
        }
    }

    /**
     * 一次生成的结果：合成后的 16:9 PNG 与溯源。
     *
     * @param id         生成结果 id（PNG 的 SHA-256）
     * @param title      展示标题（取简报 anchor）
     * @param png        合成后的 PNG 字节
     * @param width      画布宽度（1920）
     * @param height     画布高度（1080）
     * @param labels     叠加的标注词
     * @param provenance 模型、风格卡、提示词、seed 与生成时间
     */
    public record GeneratedIllustration(String id, String title, byte[] png, int width, int height,
                                        List<String> labels, IllustrationProvenance provenance) {
        public GeneratedIllustration {
            labels = labels == null ? List.of() : List.copyOf(labels);
        }
    }

    private record ModelCall(String modelId, String vendor, String prompt, long seed, ImageModelResult result) { }

    private record PassedCandidate(ModelCall call, long seed) { }

    private record CandidateOutcome(PassedCandidate passed) { }

    private record StoredResult(String id, String title, byte[] png, int width, int height, List<String> labels,
                                IllustrationProvenance provenance) {
        GeneratedIllustration toGenerated() {
            return new GeneratedIllustration(id, title, png, width, height, labels, provenance);
        }
    }

    private record LocalResult(String json, Instant expiresAt) { }

    private record LocalSpend(double spent, Instant expiresAt) { }
}
