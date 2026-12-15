package org.dromara.heron.kernel.support;

import cn.hutool.core.util.IdUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.system.api.ConfigService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * OpenAI 兼容模型入口：一次 chat/completions，用量进账本，失败不重试。
 */
@Slf4j
@Service
public class OpenAiModelClient {

    /** 模型写稿比引擎慢；审稿长提示常接近 5 分钟，默认给到 10 分钟。 */
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(600);
    private static final String FAILURE = "model_failed";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ConfigService config;
    private final Environment environment;
    private final ProductionUsageService usage;
    private final RunCostService costs;
    private final HttpClient http;
    private final Duration timeout;

    /** 测试与旧调用点：不接成本闸，保持原行为。 */
    public OpenAiModelClient(ConfigService config, Environment environment, ProductionUsageService usage) {
        this(config, environment, usage, null);
    }

    @Autowired
    public OpenAiModelClient(ConfigService config, Environment environment, ProductionUsageService usage,
                             RunCostService costs) {
        this.config = config;
        this.environment = environment;
        this.usage = usage;
        this.costs = costs;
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
     *         503 {@code model_failed} HTTP 非 2xx、输出为空、被中断或其他调用异常（先记账再抛）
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
        String baseUrl = setting("heron.model.base-url");
        String apiKey = setting("heron.model.api-key");
        if (baseUrl == null || model == null || apiKey == null) {
            throw new HeronBusinessException(503, "model_not_configured", "模型配置不完整");
        }
        if (costs != null) {
            costs.enforce(run, stage);
        }
        String callId = IdUtil.getSnowflakeNextIdStr();
        usage.start(run, stage, callId, host(baseUrl), model);
        long began = System.nanoTime();
        String userDigest = userContent instanceof String text
            ? cn.hutool.crypto.digest.DigestUtil.sha256Hex(text) : "-";
        int userChars = userContent instanceof String text ? text.length() : -1;
        log.info("模型调用开始 taskId={} stage={} model={} host={} callId={} systemSha256={} systemChars={} userSha256={} userChars={}",
            run == null ? null : run.taskId(), stage, model, host(baseUrl), callId,
            cn.hutool.crypto.digest.DigestUtil.sha256Hex(systemPrompt), systemPrompt.length(),
            userDigest, userChars);
        String payload = payload(model, systemPrompt, userContent, stage);
        HttpRequest request = HttpRequest.newBuilder(URI.create(trimSlash(baseUrl) + "/chat/completions"))
            .timeout(timeout)
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + apiKey)
            .header("User-Agent", USER_AGENT)
            .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
            .build();
        String content;
        Long inputTokens = null;
        Long outputTokens = null;
        String providerCallId = null;
        try {
            HttpResponse<String> result =
                http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (result.statusCode() / 100 != 2) {
                throw failed(run, callId, began, "模型返回 HTTP " + result.statusCode(), null);
            }
            JsonNode root = JSON.readTree(result.body());
            JsonNode message = root.path("choices").path(0).path("message").path("content");
            if (!message.isString() || message.asString().isBlank()) {
                throw failed(run, callId, began, "模型输出为空", null);
            }
            content = message.asString();
            if (root.path("id").isString()) {
                providerCallId = root.path("id").asString();
            }
            JsonNode reported = root.path("usage");
            if (reported.path("prompt_tokens").isNumber()) {
                inputTokens = reported.path("prompt_tokens").asLong();
            }
            if (reported.path("completion_tokens").isNumber()) {
                outputTokens = reported.path("completion_tokens").asLong();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failed(run, callId, began, "模型调用被中断", e);
        } catch (HeronBusinessException e) {
            throw e;
        } catch (Exception e) {
            throw failed(run, callId, began, "模型调用失败: " + e.getClass().getSimpleName(), e);
        }
        usage.complete(run, callId, providerCallId, inputTokens, outputTokens, elapsedMs(began));
        log.info("模型调用完成 taskId={} stage={} model={} inputTokens={} outputTokens={} costMs={} callId={}",
            run == null ? null : run.taskId(), stage, model, inputTokens, outputTokens, elapsedMs(began), callId);
        return content;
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
        String baseUrl = setting("heron.model.base-url");
        String model = setting("heron.model.name");
        String apiKey = setting("heron.model.api-key");
        if (requiredModel != null && !requiredModel.equals(model)) {
            throw new HeronBusinessException(503, "model_not_approved", "本任务的写作模型不在准入范围内");
        }
        if (baseUrl == null || model == null || apiKey == null) {
            throw new HeronBusinessException(503, "model_not_configured", "模型配置不完整");
        }
        log.debug("无台账模型调用开始 model={} systemSha256={}", model, cn.hutool.crypto.digest.DigestUtil.sha256Hex(systemPrompt));
        Duration requestTimeout = remaining != null && remaining.compareTo(timeout) < 0 ? remaining : timeout;
        HttpRequest request = HttpRequest.newBuilder(URI.create(trimSlash(baseUrl) + "/chat/completions"))
            .timeout(requestTimeout)
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + apiKey)
            .header("User-Agent", USER_AGENT)
            .POST(HttpRequest.BodyPublishers.ofString(payload(model, systemPrompt, userPrompt, null), StandardCharsets.UTF_8))
            .build();
        try {
            HttpResponse<String> result = sendWithRetry(request, model);
            if (result.statusCode() / 100 != 2) {
                // 网关的 400 分不清是上下文超长、内容被拒还是参数不支持；带回一段响应体才查得下去。
                log.warn("无台账模型调用返回非 2xx model={} status={} body={}", model, result.statusCode(),
                    abbreviate(result.body(), 400));
                throw new HeronBusinessException(503, FAILURE, "模型返回 HTTP " + result.statusCode());
            }
            JsonNode message = JSON.readTree(result.body()).path("choices").path(0).path("message").path("content");
            if (!message.isString() || message.asString().isBlank()) {
                log.warn("无台账模型调用输出为空 model={}", model);
                throw new HeronBusinessException(503, FAILURE, "模型输出为空");
            }
            log.debug("无台账模型调用完成 model={} chars={}", model, message.asString().length());
            return message.asString();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("无台账模型调用被中断 model={}", model);
            throw new HeronBusinessException(503, FAILURE, "模型调用被中断");
        } catch (HeronBusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("无台账模型调用失败 model={} reason={}", model, e.toString());
            throw new HeronBusinessException(503, FAILURE, "模型调用失败: " + e.getClass().getSimpleName());
        }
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
        // 结构化 JSON 不需要长推理；可配 off/low 让规划在预算内返回，默认不改变既有行为。
        String effort = setting("heron.model.reasoning-effort");
        if (effort != null && !effort.isBlank()) {
            body.put("reasoning_effort", effort);
        }
        Double temperature = temperature(stage);
        if (temperature != null) {
            body.put("temperature", temperature);
        }
        return JSON.writeValueAsString(body);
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
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    /** 失败先记账再抛：账本状态由 ProductionRunner 的 unknown 兜底接管。 */
    private HeronBusinessException failed(ProductionRunVo run, String callId, long began,
                                          String reason, Exception cause) {
        usage.fail(run, callId, FAILURE, elapsedMs(began));
        log.warn("模型调用失败 taskId={} callId={} costMs={} reason={}",
            run == null ? null : run.taskId(), callId, elapsedMs(began), reason);
        HeronBusinessException error = new HeronBusinessException(503, FAILURE, reason);
        if (cause != null) {
            error.initCause(cause);
        }
        return error;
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

    /** 日志里的响应体只留开头一段，避免整段 HTML 错误页淹没日志。 */
    private static String abbreviate(String value, int max) {
        if (value == null) return "";
        String oneLine = value.replaceAll("\\s+", " ").strip();
        return oneLine.length() <= max ? oneLine : oneLine.substring(0, max) + "…";
    }

    /** 上游 429/5xx 与连接异常退避后再试一次；400 这类内容错误不重试，重发只会同样失败。 */
    private HttpResponse<String> sendWithRetry(HttpRequest request, String model) throws java.io.IOException, InterruptedException {
        try {
            HttpResponse<String> first = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (!retryable(first.statusCode())) return first;
            log.info("模型调用上游瞬断，退避后重试一次 model={} status={}", model, first.statusCode());
        } catch (java.io.IOException first) {
            // 连接失败、读超时、TLS 握手失败都属于瞬时；机器休眠后内核恢复时这类错误最常见。
            // 一次不重试就把整题判成 model_failed，代价远大于多等 3 秒。
            log.info("模型调用连接失败，退避后重试一次 model={} reason={}", model,
                first.getClass().getSimpleName());
            Thread.sleep(RETRY_BACKOFF_MS);
            return http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }
        Thread.sleep(RETRY_BACKOFF_MS);
        return http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static boolean retryable(int status) {
        return status == 429 || status >= 500;
    }

}
