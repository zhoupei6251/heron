package org.dromara.heron.kernel.support;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.illustration.model.ModelRegistry;
import org.dromara.system.api.ConfigService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * OpenAI 兼容模型入口。逐次记录 HTTP 调用，生产任务在上层决定重试。
 */
@Slf4j
@Service
public class OpenAiModelClient {

    /** 模型写稿比引擎慢；审稿长提示常接近 5 分钟，默认给到 10 分钟。 */
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(600);
    private static final String FAILURE = "model_failed";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 用户明确批准的模型白名单；未在此列且未经用户许可的模型在发出 HTTP 请求前直接拒绝。 */
    public static final Set<String> APPROVED_MODELS = Set.of(
        "deepseek/deepseek-v4.1-flash", "z-ai/glm-5.3-flash", "typesafe/jev");
    /** 运维显式追加已批准模型时使用；未配置时只认内置白名单，不能用空配置放宽。 */
    private static final String APPROVED_MODELS_KEY = "heron.model.approved-names";

    private final ConfigService config;
    private final Environment environment;
    private final ProductionUsageService usage;
    private final RunCostService costs;
    private final ModelRegistry models;
    private final HttpClient http;
    private final Duration timeout;
    /** 模型 → 限流冷却状态；成功一次即清除。 */
    private final Map<String, Cooldown> cooldowns = new ConcurrentHashMap<>();

    /** 测试与旧调用点：不接成本闸与模型注册表，保持原行为。 */
    public OpenAiModelClient(ConfigService config, Environment environment, ProductionUsageService usage) {
        this(config, environment, usage, null, null);
    }

    @Autowired
    public OpenAiModelClient(ConfigService config, Environment environment, ProductionUsageService usage,
                             RunCostService costs, ModelRegistry models) {
        this.config = config;
        this.environment = environment;
        this.usage = usage;
        this.costs = costs;
        this.models = models;
        this.timeout = timeout();
        this.http = HttpClient.newBuilder().connectTimeout(this.timeout).build();
    }

    /** 超时可按 heron.model.timeout-seconds 调整；非法值退回默认，下限 30 秒。 */
    private Duration timeout() {
        String value = setting("heron.model.timeout-seconds");
        if (value == null) return DEFAULT_TIMEOUT;
        try {
            return Duration.ofSeconds(Math.max(30, Integer.parseInt(value)));
        } catch (NumberFormatException e) {
            log.warn("模型超时配置不合法，使用默认值 value={}", value);
            return DEFAULT_TIMEOUT;
        }
    }

    /**
     * 带任务上下文的对话调用：使用默认模型，成功/失败都写入用量账本。
     *
     * @return 模型文本
     * @throws HeronBusinessException 503 {@code model_not_configured} 配置不完整；
     *         503 {@code model_failed} HTTP 非 2xx、输出为空、被中断或其他调用异常（先记账再抛）；
     *         503 {@code model_rate_limited} 限流（429）或同模型冷却中；
     *         503 {@code model_refused} 拒答或内容过滤、{@code model_output_truncated} 空输出被长度上限截断
     */
    public String chat(ProductionRunVo run, String stage, String systemPrompt, String userPrompt) {
        return request(run, stage, modelName(), systemPrompt, userPrompt);
    }

    /** 指定模型的对话调用，用于与作者模型分离的独立审稿。 */
    public String chat(ProductionRunVo run, String stage, String model, String systemPrompt, String userPrompt) {
        return request(run, stage, model, systemPrompt, userPrompt);
    }

    /**
     * 视觉审稿模型名。
     *
     * @return 配置的模型名；未配置返回 null，调用方据此退化为不评画面/纯文本审稿
     */
    public String visionReviewModel() {
        return setting("heron.model.quality-vision-name");
    }

    /**
     * 视觉审查调用：把 PNG 以 base64 data URL 附在用户消息里，交给指定视觉模型。
     *
     * @param visualModel 视觉模型名（来自 {@link #visionReviewModel()}）
     * @return 模型文本
     * @throws HeronBusinessException 配置不完整或调用失败（同 {@link #chat}）
     */
    public String chatWithContactSheet(ProductionRunVo run, String stage, String visualModel,
                                String systemPrompt, String userPrompt, byte[] png) {
        return request(run, stage, visualModel, systemPrompt, List.of(
            Map.of("type", "text", "text", userPrompt),
            Map.of("type", "image_url", "image_url", Map.of("url", "data:image/png;base64," + Base64.getEncoder().encodeToString(png)))));
    }

    private String request(ProductionRunVo run, String stage, String model, String systemPrompt, Object userContent) {
        return request(run, stage, model, systemPrompt, userContent, timeout);
    }

    /** 图文节点每次调用按实际模型准入、阶段超时及任务账本执行，重试由上层预算统一控制。 */
    public String chatApproved(ProductionRunVo run, String stage, String requiredModel, String systemPrompt,
                               String userPrompt, Duration remaining) {
        String model = modelName();
        if (requiredModel != null && !requiredModel.equals(model)) {
            throw new HeronBusinessException(503, "model_not_approved", "本任务的写作模型不在准入范围内");
        }
        Duration limit = remaining != null && remaining.compareTo(timeout) < 0 ? remaining : timeout;
        return request(run, stage, model, systemPrompt, userPrompt, limit);
    }

    private String request(ProductionRunVo run, String stage, String model, String systemPrompt,
                           Object userContent, Duration limit) {
        String baseUrl = setting("heron.model.base-url");
        String apiKey = setting("heron.model.api-key");
        if (baseUrl == null || model == null || apiKey == null) {
            throw new HeronBusinessException(503, "model_not_configured", "模型配置不完整");
        }
        if (!approvedModels().contains(model)) {
            log.warn("模型准入闸拒绝未批准模型 model={} stage={} taskId={}", model, stage,
                run == null ? null : run.taskId());
            throw new HeronBusinessException(503, "model_not_approved", "模型不在已批准白名单内：" + model);
        }
        if (run != null && costs != null) {
            costs.enforce(run, stage);
        }
        String body = payload(model, systemPrompt, userContent, stage);
        HttpRequest request = HttpRequest.newBuilder(URI.create(trimSlash(baseUrl) + "/chat/completions"))
            .timeout(limit)
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + apiKey)
            .header("User-Agent", USER_AGENT)
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
            .build();
        // 轻量选择调用允许对可重试失败退避一次；生产任务只对 2xx 空输出重试一次：
        // 实测 deepseek 偶发 200 但 content 为空（仅 reasoning_content），直接终止会误杀整条 Run。
        boolean lightweight = run == null && stage == null;
        int lightweightRetriesLeft = lightweight ? 1 : 0;
        boolean blankRetryUsed = false;
        String inputSha = DigestUtil.sha256Hex(body);
        while (true) {
            // 别的调用刚被限流时先等共享冷却，避免并发任务各自再撞一次 429。
            awaitCooldown(model);
            String callId = IdUtil.getSnowflakeNextIdStr();
            if (run != null) {
                usage.start(run, stage, callId, host(baseUrl), model);
            }
            log.info("模型调用开始 taskId={} stage={} model={} callId={} systemSha256={} inputSha256={} inputChars={}",
                run == null ? null : run.taskId(), stage, model, callId,
                DigestUtil.sha256Hex(systemPrompt), inputSha, body.length());
            Attempt attempt = new Attempt(inputSha);
            long began = System.nanoTime();
            attempt.send(http, request);
            long elapsed = elapsedMs(began);
            recordAttempt(run, stage, model, callId, body, apiKey, attempt, elapsed);
            if (attempt.failure == null) {
                cooldowns.remove(model);
                return attempt.output;
            }
            if (attempt.rateLimited) {
                coolDown(model, attempt.retryAfterMs);
            }
            boolean retryNow = lightweight
                ? attempt.retryable && lightweightRetriesLeft > 0
                : attempt.blankOutput && !blankRetryUsed;
            if (!retryNow) {
                throw attempt.failure;
            }
            if (lightweight) lightweightRetriesLeft--;
            else blankRetryUsed = true;
            if (attempt.rateLimited) {
                continue;
            }
            try {
                Thread.sleep(RETRY_BACKOFF_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new HeronBusinessException(503, FAILURE, "模型调用被中断", e);
            }
        }
    }

    /**
     * 同模型共享限流冷却：等待超过上限直接失败，让上层降级或换模型，不让工作线程白等。
     * shortcut: 冷却只在本进程内共享，多实例部署时各自冷却；多实例时再换 Redis。
     */
    private void awaitCooldown(String model) {
        Cooldown state = cooldowns.get(model);
        if (state == null || state.until == null) {
            return;
        }
        long waitMs = Duration.between(Instant.now(), state.until).toMillis();
        if (waitMs <= 0) {
            return;
        }
        if (waitMs > MAX_COOLDOWN_WAIT_MS) {
            throw new HeronBusinessException(503, "model_rate_limited",
                "模型 " + model + " 限流冷却中（约 " + (waitMs / 1000) + " 秒），稍后重试");
        }
        log.info("模型限流冷却中，等待后发送 model={} waitMs={}", model, waitMs);
        try {
            Thread.sleep(waitMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new HeronBusinessException(503, FAILURE, "模型调用被中断", e);
        }
    }

    /** 登记一次限流：指数退避与 Retry-After 取较大值，只延后、不缩短已有的冷却截止时间。 */
    private void coolDown(String model, Long retryAfterMs) {
        Instant now = Instant.now();
        cooldowns.compute(model, (key, state) -> {
            Cooldown next = state == null ? new Cooldown() : state;
            next.strikes++;
            long backoff = Math.min(COOLDOWN_BASE_MS << Math.min(next.strikes - 1, 5), COOLDOWN_BASE_MS << 5);
            long requested = retryAfterMs == null ? 0 : Math.max(retryAfterMs, 0);
            Instant until = now.plusMillis(Math.max(backoff, requested));
            if (next.until == null || until.isAfter(next.until)) {
                next.until = until;
            }
            return next;
        });
        log.warn("模型被限流，进入共享冷却 model={} retryAfterMs={}", model, retryAfterMs);
    }

    /** 解析 {@code Retry-After}：秒数或 HTTP 日期两种格式，缺失或非法按 0 处理。 */
    static long retryAfterMillis(String header, Instant now) {
        if (header == null || header.isBlank()) {
            return 0L;
        }
        String text = header.strip();
        try {
            return Math.max(0L, Long.parseLong(text) * 1000L);
        } catch (NumberFormatException ignored) {
            try {
                return Math.max(0L, Duration.between(now,
                    ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()).toMillis());
            } catch (DateTimeParseException invalid) {
                return 0L;
            }
        }
    }

    /** 单个模型的限流冷却状态：连续限流次数与冷却截止时间。 */
    private static final class Cooldown {
        private int strikes;
        private Instant until;
    }

    /** 每个 HTTP 请求独立解析，空内容也保留供应商已上报的用量。 */
    private static final class Attempt {
        private final String startedAt = Instant.now().toString();
        private final String debugDir = System.getProperty("heron.article.debug-dir");
        private final String inputSha;
        private String providerCallId;
        private Long inputTokens;
        private Long outputTokens;
        private JsonNode usage;
        private String output;
        private String finishReason;
        private HeronBusinessException failure;
        private boolean retryable;
        private boolean blankOutput;
        private boolean rateLimited;
        private Long retryAfterMs;

        Attempt(String inputSha) {
            this.inputSha = inputSha;
        }

        void send(HttpClient http, HttpRequest request) {
            try {
                HttpResponse<String> result = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                JsonNode root = null;
                try {
                    root = JSON.readTree(result.body());
                    usage = root.path("usage");
                    providerCallId = root.path("id").isString() ? root.path("id").asString() : null;
                    inputTokens = tokens(usage.path("prompt_tokens"));
                    outputTokens = tokens(usage.path("completion_tokens"));
                } catch (RuntimeException ignored) {
                    // 非 JSON 错误体仍保留 HTTP 失败语义；用量若有则在成功分支已解析。
                }
                if (result.statusCode() / 100 != 2) {
                    retryable = result.statusCode() == 429 || result.statusCode() >= 500;
                    if (result.statusCode() == 429) {
                        rateLimited = true;
                        retryAfterMs = retryAfterMillis(result.headers().firstValue("Retry-After").orElse(null), Instant.now());
                        failure = new HeronBusinessException(503, "model_rate_limited", "模型返回 HTTP 429（限流）");
                        return;
                    }
                    failure = new HeronBusinessException(503, FAILURE, "模型返回 HTTP " + result.statusCode());
                    return;
                }
                if (root == null) {
                    failure = new HeronBusinessException(503, FAILURE, "模型响应不是合法 JSON");
                    return;
                }
                // 失败分类按供应商的强类型字段判，不靠提示词关键词：拒答看 refusal / content_filter，
                // 截断看 finish_reason=length；这两类都不重试，避免把半截输出交给下游解析后才报错。
                JsonNode choice = root.path("choices").path(0);
                finishReason = choice.path("finish_reason").asString("");
                JsonNode message = choice.path("message");
                output = message.path("content").isString() ? message.path("content").asString() : null;
                String refusal = message.path("refusal").asString("").strip();
                if (!refusal.isEmpty() || "content_filter".equals(finishReason)) {
                    failure = new HeronBusinessException(503, "model_refused",
                        refusal.isEmpty() ? "模型拒答（finish_reason=content_filter）" : "模型拒答：" + clip(refusal));
                    return;
                }
                if ("length".equals(finishReason) && (output == null || output.isBlank())) {
                    failure = new HeronBusinessException(503, "model_output_truncated",
                        "模型输出被长度上限截断（finish_reason=length）");
                    return;
                }
                if (output == null || output.isBlank()) {
                    blankOutput = true;
                    retryable = true;
                    failure = new HeronBusinessException(503, FAILURE, "模型输出为空");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                failure = new HeronBusinessException(503, FAILURE, "模型调用被中断", e);
            } catch (Exception e) {
                retryable = e instanceof IOException;
                failure = new HeronBusinessException(503, FAILURE, "模型调用失败: " + e.getClass().getSimpleName(), e);
            }
        }

        private static Long tokens(JsonNode value) {
            return value.isIntegralNumber() && value.canConvertToLong() && value.asLong() >= 0 ? value.asLong() : null;
        }
    }

    private void recordAttempt(ProductionRunVo run, String stage, String model, String callId, String body,
                               String apiKey, Attempt attempt, long elapsed) {
        ObjectNode record = JSON.createObjectNode().put("callId", callId).put("startedAt", attempt.startedAt)
            .put("taskId", run == null ? null : Long.toString(run.taskId())).put("stage", stage).put("model", model)
            .put("attemptNo", run == null ? null : Integer.valueOf(run.attemptNo()))
            .put("elapsedMs", elapsed).put("inputTokens", attempt.inputTokens).put("outputTokens", attempt.outputTokens)
            .put("inputSha256", attempt.inputSha).put("inputChars", body.length())
            .put("outputSha256", attempt.output == null ? null : DigestUtil.sha256Hex(attempt.output))
            .put("outputChars", attempt.output == null ? 0 : attempt.output.length())
            .put("finishReason", attempt.finishReason)
            .put("failureCode", attempt.failure == null ? null : attempt.failure.getCode())
            .put("failureReason", attempt.failure == null ? null : attempt.failure.getMessage());
        recordProviderCost(record, attempt.usage);
        recordCost(record, attempt);
        log.info("模型调用记录 {}", record.toString());
        // 有内容但被长度上限截断：仍按成功返回（不改变既有产线行为），只留痕便于定位下游解析失败。
        if ("length".equals(attempt.finishReason) && attempt.failure == null) {
            log.warn("模型输出被长度上限截断但仍返回 callId={} stage={} model={} outputChars={}",
                callId, stage, model, attempt.output.length());
        }
        if (attempt.debugDir != null && !attempt.debugDir.isBlank()
            && ("article.direct".equals(stage) || run != null && run.bizType() == ProductionBizType.article_line)) {
            try {
                Path dir = Files.createDirectories(Path.of(attempt.debugDir));
                record.set("input", JSON.readTree(body));
                record.put("output", attempt.output);
                Files.writeString(dir.resolve("model-" + callId + ".json"), record.toString().replace(apiKey, "[redacted]"),
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            } catch (IOException | RuntimeException e) {
                log.warn("模型调用快照落盘失败 callId={} reason={}", callId, e.getClass().getSimpleName());
            }
        }
        if (run != null) {
            if (attempt.failure == null) {
                usage.complete(run, callId, attempt.providerCallId, attempt.inputTokens, attempt.outputTokens, elapsed);
            } else {
                usage.fail(run, callId, attempt.failure.getCode(), attempt.providerCallId, attempt.inputTokens, attempt.outputTokens, elapsed);
            }
        }
    }

    /** 供应商若回报 cost/currency，原样落快照；不据此推断人民币。 */
    private static void recordProviderCost(ObjectNode record, JsonNode usage) {
        if (usage == null || usage.isMissingNode()) {
            return;
        }
        JsonNode cost = usage.path("cost");
        if (!cost.isMissingNode() && !cost.isNull()) {
            if (cost.isNumber()) {
                record.put("providerCost", cost.doubleValue());
            } else {
                record.put("providerCost", cost.asString());
            }
        }
        if (usage.has("currency")) {
            record.put("providerCostCurrency", usage.path("currency").asString());
        }
    }

    /** 折算价只认当前配置和供应商 token；未报用量或价格不全时不可当作免费。 */
    private void recordCost(ObjectNode record, Attempt attempt) {
        ModelPrice price = resolveModelPrice(record);
        if (price == null && attempt.usage != null && attempt.usage.has("cost")) {
            record.put("costStatus", "model_price_unknown");
        }
        record.putNull("costCny");
        if (attempt.inputTokens == null || attempt.outputTokens == null) {
            record.put("costStatus", "usage_unknown");
            return;
        }
        if (price == null) {
            return;
        }
        try {
            if (price.priceIn().signum() <= 0 || price.priceOut().signum() <= 0) {
                record.put("costStatus", "price_unknown");
                return;
            }
            record.put("costCny", price.amount(attempt.inputTokens, attempt.outputTokens));
            record.put("costStatus", "calculated");
        } catch (RuntimeException e) {
            record.put("costStatus", "price_unavailable");
            log.warn("读取模型单价失败 callId={} reason={}", record.path("callId").asString(), e.getClass().getSimpleName());
        }
    }

    /**
     * 审稿等独立模型：配置单价只用于本次请求的 model 字段，不混用主笔单价。
     */
    private ModelPrice resolveModelPrice(ObjectNode record) {
        if (config == null || environment == null) {
            return null;
        }
        String model = record.path("model").asString(null);
        String configured = modelName();
        if (model == null || model.isBlank() || configured == null || model.equals(configured)) {
            try {
                return ModelPriceConfig.of(config, environment).price();
            } catch (RuntimeException e) {
                log.warn("读取模型单价失败 callId={} reason={}", record.path("callId").asString(), e.getClass().getSimpleName());
                return null;
            }
        }
        return null;
    }

    /**
     * 没有任务上下文的轻量调用（例如挑排版模板）：不写用量表，失败照常抛。
     * 用量台账只记成片生产，不记运维时的选择动作。
     */
    public String chatWithoutUsage(String systemPrompt, String userPrompt) {
        return chatWithoutUsage(systemPrompt, userPrompt, null);
    }

    /** 在实际请求处限制模型，避免配置切换后自动任务请求未准入模型。 */
    public String chatWithoutUsage(String systemPrompt, String userPrompt, String requiredModel) {
        return chatWithoutUsage(systemPrompt, userPrompt, requiredModel, null);
    }

    /** 有阶段预算的调用用剩余时间缩短本次 HTTP 超时，不扩大模型客户端原有上限。 */
    public String chatWithoutUsage(String systemPrompt, String userPrompt, String requiredModel, Duration remaining) {
        String stage = requiredModel == null ? null : "article.direct";
        return chatApproved(null, stage, requiredModel, systemPrompt, userPrompt, remaining);
    }

    /**
     * 轻量选择调用（选题抽卡、知识选题）：优先走 {@code heron.model.light-name}，未配置回落主模型。
     *
     * <p>默认是 CommandCode 免费模型，复用主模型的 base-url 与 api-key，所以主端点必须是 CommandCode。
     * 不写用量表；失败照常抛，由调用方按原有退路处理，不在这里悄悄切回主模型。
     * 免费模型的提供方可能留存并拿提示词训练：只给素材全是公开内容、失败已有退路的调用，
     * 未发布稿件、成片改写、内部归因数据不要走这里。
     *
     * <p>只接两个（2026-12-16 核实，都写「免费档结束为止」，可能随时停；额度按账号、按模型各自每天 1000 次，UTC 0 点重置）：
     * <ul>
     *   <li>{@code recursive/flint-v1.1:free}：Flint 1.1，256K 上下文，默认</li>
     *   <li>{@code reflection/beam-contributor:free}：Beam 1.0 Contributor，1M 上下文；Flint 额度用尽、下线或输入超 256K 时换它</li>
     * </ul>
     *
     * <p>定期复核（建议每两周；日志出现 {@code model_rate_limited} 或 HTTP 404 时立即查）：
     * <ol>
     *   <li>{@code GET https://api.commandcode.ai/provider/v1/models}：id 仍在，且 supported_endpoints 含 /chat/completions</li>
     *   <li>https://commandcode.ai/docs/resources/pricing-limits：仍免费、每日上限没变</li>
     *   <li>不再免费：参数表把 {@code heron.model.light-name} 设成与 {@code heron.model.name} 相同即停用，
     *       再同步改 application-*.yml 的默认值；不要让它变成付费型号却没人知道</li>
     * </ol>
     */
    public String chatLight(String systemPrompt, String userPrompt) {
        String light = setting("heron.model.light-name");
        return request(null, null, light != null ? light : modelName(), systemPrompt, userPrompt);
    }

    /**
     * 组装 OpenAI 兼容请求体。
     *
     * <p>温度按阶段可选：先读 {@code heron.model.temperature.<stage>}，再退回 {@code heron.model.temperature}；
     * 都未配置时不发送该字段，保持供应商默认，避免悄悄改变既有产线行为。非法值只告警并跳过。
     */
    private String payload(String model, String systemPrompt, Object userContent, String stage) {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", List.of(
            Map.of("role", "system", "content", systemPrompt),
            Map.of("role", "user", "content", userContent)));
        // 模型 JSON 声明的 reasoning.effort 优先；未声明再退回全局配置，都没有则不发送。
        String effort = reasoningEffort(model);
        if (effort != null && !effort.isBlank()) {
            body.put("reasoning_effort", effort);
        }
        Double temperature = temperature(stage);
        if (temperature != null) {
            body.put("temperature", temperature);
        }
        return JSON.writeValueAsString(body);
    }

    /**
     * 思考强度：模型 JSON 的 {@code reasoning.effort} 优先，未登记或未声明时退回全局
     * {@code heron.model.reasoning-effort}。
     */
    private String reasoningEffort(String model) {
        if (models != null) {
            String declared = models.textReasoningEffort(model).orElse(null);
            if (declared != null) {
                return declared;
            }
        }
        return setting("heron.model.reasoning-effort");
    }

    /** 阶段专属温度优先于全局温度；阶段值非法时退回全局，两者都不可用则不发送字段。 */
    private Double temperature(String stage) {
        Double scoped = parseTemperature(stage == null ? null : setting("heron.model.temperature." + stage));
        return scoped != null ? scoped : parseTemperature(setting("heron.model.temperature"));
    }

    private Double parseTemperature(String value) {
        if (value == null) {
            return null;
        }
        try {
            double parsed = Double.parseDouble(value);
            if (parsed >= 0 && parsed <= 2) {
                return parsed;
            }
            log.warn("模型温度超出 0–2，忽略 value={}", value);
        } catch (NumberFormatException e) {
            log.warn("模型温度配置不合法，忽略 value={}", value);
        }
        return null;
    }

    /** 部署侧要记录"这条结果由哪个模型档位产出"，只给逻辑名，不外泄密钥。 */
    public String modelName() {
        return setting("heron.model.name");
    }

    /** 当前 Run 任务已发出的模型调用数（含失败/未知），供图文 Run 级预算统一扣减。 */
    public long callsUsed(long taskId) {
        return usage == null || taskId <= 0 ? 0 : usage.totalCalls(taskId);
    }

    /** 非 OpenAiModelClient 路径（如 AgentScope 模型 Bean）复用同一份模型白名单。 */
    public boolean isApprovedModel(String model) {
        return model != null && approvedModels().contains(model);
    }

    /** 生效的已批准模型集合：内置白名单 + 运维显式配置项，空白配置不放宽。 */
    private Set<String> approvedModels() {
        String configured = setting(APPROVED_MODELS_KEY);
        if (configured == null) return APPROVED_MODELS;
        Set<String> extra = Arrays.stream(configured.split(","))
            .map(String::trim).filter(name -> !name.isBlank()).collect(Collectors.toUnmodifiableSet());
        if (extra.isEmpty()) return APPROVED_MODELS;
        java.util.Set<String> merged = new java.util.LinkedHashSet<>(APPROVED_MODELS);
        merged.addAll(extra);
        return Set.copyOf(merged);
    }

    /** 参数表优先，环境变量与 yml 兜底；空白等同于未配置。 */
    private String setting(String key) {
        // 单测会用 null 依赖构造桩对象，这里保持可空。
        String value = config == null ? null : config.getConfigValue(key);
        if (value == null || value.isBlank()) {
            value = environment == null ? null : environment.getProperty(key);
        }
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static final long RETRY_BACKOFF_MS = 3000L;
    /** 限流冷却：首次 5 秒起指数退避，单次调用最多等 30 秒，超过直接失败。 */
    private static final long COOLDOWN_BASE_MS = 5000L;
    private static final long MAX_COOLDOWN_WAIT_MS = 30_000L;
    private static final int REFUSAL_CLIP = 200;
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static String clip(String text) {
        return text.length() <= REFUSAL_CLIP ? text : text.substring(0, REFUSAL_CLIP);
    }

    private static long elapsedMs(long beganNanos) {
        return Math.max((System.nanoTime() - beganNanos) / 1_000_000, 0);
    }

    private static String host(String baseUrl) {
        try {
            return URI.create(baseUrl).getHost();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String trimSlash(String baseUrl) {
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

}
