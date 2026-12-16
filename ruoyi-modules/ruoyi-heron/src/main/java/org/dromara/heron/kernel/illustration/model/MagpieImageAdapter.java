package org.dromara.heron.kernel.illustration.model;

import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Magpie 本机网关图片模型适配器（OpenAI 兼容 {@code POST {baseUrl}/images/generations}）。
 *
 * <p>请求：{@code {"model":"group/heron-image","prompt":"...","n":1}}，Bearer 网关密钥（本机回环可填任意值）；
 * 地址来自模型定义 JSON 的 {@code baseUrl}（可选由 {@code heron.illustration.magpie-base-url} / {@code MAGPIE_BASE_URL}
 * 覆盖）；响应取 {@code data[0].b64_json} 与 {@code mime_type}。不重试，错误归一化为
 * {@code illustration_model_auth} / {@code illustration_model_rate_limit} / {@code illustration_model_upstream}。
 *
 * <p>走网关的 OpenAI 兼容图片接口而不是 {@code /mcp/magpie/image} 的 MCP 端点：同为 Magpie 的 image 出口，
 * 但无需 MCP 会话握手、SSE 解析与 {@code generation_result} 轮询，请求形状与 Cloudflare 适配器一致。
 * 出网用 JDK {@link HttpClient}（kernel 包按 {@code PackageBoundaryTest} 禁止依赖 intake）；构造器保留包内可见的
 * 桩传输接缝供单测注入。
 */
@Slf4j
@Component
public class MagpieImageAdapter implements ImageModelAdapter {

    /** 厂商键，与模型定义文件的 {@code vendor} 一致。 */
    public static final String VENDOR = "magpie";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(120);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String overrideBaseUrl;
    private final String apiKey;
    private final Transport transport;

    /** 出网接缝：默认走 JDK HttpClient；单测注入桩传输校验请求形状与错误归一化。 */
    @FunctionalInterface
    interface Transport {
        /**
         * 发送一次 JSON POST。
         *
         * @return HTTP 状态码与响应体文本
         */
        Response send(String url, Map<String, String> headers, String body) throws IOException, InterruptedException;
    }

    /** 桩传输的简化响应，不依赖 HttpResponse 的构造细节。 */
    record Response(int status, String body) { }

    /**
     * Spring 装配构造器：网关地址默认取模型定义 JSON 的 {@code baseUrl}，配置或环境变量非空时覆盖。
     *
     * @param overrideBaseUrl 可选覆盖地址，配置优先于 {@code MAGPIE_BASE_URL}；为空时使用模型 JSON 的 baseUrl
     * @param apiKey          网关密钥，配置优先于 {@code MAGPIE_API_KEY}；本机回环任意值均可
     */
    @Autowired
    public MagpieImageAdapter(
        @Value("${heron.illustration.magpie-base-url:${MAGPIE_BASE_URL:}}") String overrideBaseUrl,
        @Value("${heron.illustration.magpie-api-key:${MAGPIE_API_KEY:magpie}}") String apiKey) {
        this(overrideBaseUrl, apiKey, httpTransport());
    }

    /** 单测构造器：注入桩传输，避免真实出网。 */
    MagpieImageAdapter(String overrideBaseUrl, String apiKey, Transport transport) {
        this.overrideBaseUrl = trimTrailingSlashes(overrideBaseUrl);
        this.apiKey = apiKey == null ? "" : apiKey.strip();
        this.transport = transport;
    }

    @Override
    public String vendor() {
        return VENDOR;
    }

    /** 网关地址由模型 JSON 的 baseUrl 提供；本机回环不强制鉴权，默认视为可用。 */
    @Override
    public boolean configured() {
        return true;
    }

    @Override
    public Set<String> supportedOutputFormats() {
        return Set.of("jpeg", "png");
    }

    @Override
    public int maxSteps() {
        return 8;
    }

    @Override
    public boolean supportsReferenceImage() {
        return false;
    }

    /**
     * 生成图片：POST {@code {baseUrl}/images/generations}，解析 {@code data[0].b64_json}。
     *
     * @throws HeronBusinessException 503 {@code illustration_model_unavailable} 未配置网关地址；
     *         502 {@code illustration_model_auth} 401/403；
     *         429 {@code illustration_model_rate_limit} 429 或返回含 rate limit 语义；
     *         502 {@code illustration_model_upstream} 其他上游/解析/网络错误
     */
    @Override
    public ImageModelResult generate(ImageModelRequest request) {
        String baseUrl = overrideBaseUrl.isEmpty() ? trimTrailingSlashes(request.baseUrl()) : overrideBaseUrl;
        if (baseUrl.isEmpty()) {
            throw new HeronBusinessException(503, "illustration_model_unavailable",
                "Magpie 生图网关缺少 baseUrl（vendor=" + VENDOR + " modelId=" + request.modelId() + "）");
        }
        String model = Objects.toString(request.model(), "").strip();
        if (model.isEmpty()) {
            throw failure(request, 502, "upstream", "illustration_model_upstream", "缺少厂商模型名", null);
        }
        ObjectNode payload = JSON.createObjectNode();
        payload.put("model", model);
        payload.put("prompt", request.prompt() == null ? "" : request.prompt());
        payload.put("n", 1);
        if (request.size() != null && !request.size().isBlank()) {
            payload.put("size", request.size().strip());
        }
        if (request.quality() != null && !request.quality().isBlank()) {
            payload.put("quality", request.quality().strip());
        }
        Map<String, String> headers = apiKey.isEmpty()
            ? Map.of("Content-Type", "application/json")
            : Map.of("Authorization", "Bearer " + apiKey, "Content-Type", "application/json");
        Response response;
        try {
            response = transport.send(baseUrl + "/images/generations", headers, payload.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure(request, 502, "interrupted", "illustration_model_upstream", "请求被中断", e);
        } catch (IOException | RuntimeException e) {
            String detail = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
            throw failure(request, 502, "network", "illustration_model_upstream", detail, e);
        }
        int status = response.status();
        String body = response.body() == null ? "" : response.body();
        JsonNode root;
        try {
            root = JSON.readTree(body);
        } catch (RuntimeException e) {
            root = null;
        }
        String error = root == null ? "" : root.path("error").path("message").asString("").strip();
        if (status == 401 || status == 403) {
            throw failure(request, 502, "auth", "illustration_model_auth",
                "HTTP " + status + errorSuffix(error), null);
        }
        if (status == 429 || isRateLimit(error)) {
            throw failure(request, 429, "rate_limit", "illustration_model_rate_limit",
                "HTTP " + status + errorSuffix(error), null);
        }
        if (root == null) {
            throw failure(request, 502, "upstream", "illustration_model_upstream",
                "HTTP " + status + " 响应无法解析为 JSON", null);
        }
        if (status / 100 != 2) {
            String detail = error.isBlank() ? "HTTP " + status : error;
            throw failure(request, 502, "upstream", "illustration_model_upstream", detail, null);
        }
        JsonNode item = root.path("data").path(0);
        String encoded = item.path("b64_json").asString("").strip();
        if (encoded.isEmpty()) {
            String detail = error.isBlank() ? "响应缺少 data[0].b64_json" : error;
            throw failure(request, 502, "upstream", "illustration_model_upstream", detail, null);
        }
        String mediaType = item.path("mime_type").asString("").strip();
        if (mediaType.isEmpty()) {
            mediaType = "image/jpeg";
        }
        byte[] image;
        try {
            image = Base64.getDecoder().decode(encoded.replaceAll("\\s+", ""));
        } catch (IllegalArgumentException e) {
            throw failure(request, 502, "upstream", "illustration_model_upstream",
                "data[0].b64_json 无法 base64 解码", e);
        }
        if (image.length == 0) {
            throw failure(request, 502, "upstream", "illustration_model_upstream", "data[0].b64_json 为空图片", null);
        }
        String actualModel = root.path("model").asString("").strip();
        if (actualModel.isEmpty()) {
            actualModel = model;
        }
        log.info("插画模型调用成功 vendor={} modelId={} model={} actualModel={} httpStatus={} bytes={} mediaType={}",
            VENDOR, request.modelId(), model, actualModel, status, image.length, mediaType);
        // Magpie 图片接口不接受 seed 输入；结果原样回传请求 seed 与路由到的底层模型供溯源。
        return new ImageModelResult(image, mediaType, request.modelId(), actualModel, request.seed());
    }

    private static Transport httpTransport() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
        return (url, headers, body) -> {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(REQUEST_TIMEOUT)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
            headers.forEach(builder::header);
            HttpResponse<String> response = client.send(builder.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return new Response(response.statusCode(), response.body());
        };
    }

    private static String trimTrailingSlashes(String value) {
        String s = value == null ? "" : value.strip();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static boolean isRateLimit(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains("rate limit") || lower.contains("rate-limit") || lower.contains("too many requests");
    }

    private static String errorSuffix(String errors) {
        return errors.isBlank() ? "" : "：" + errors;
    }

    private HeronBusinessException failure(ImageModelRequest request, int status, String kind, String code,
                                           String detail, Throwable cause) {
        log.warn("插画模型调用失败 vendor={} modelId={} kind={} code={} httpStatus={} detail={}",
            VENDOR, request.modelId(), kind, code, status, detail);
        String message = "Magpie 生图网关调用失败（vendor=" + VENDOR + " modelId=" + request.modelId()
            + " " + kind + "）：" + detail;
        return new HeronBusinessException(status, code, message, cause);
    }
}
