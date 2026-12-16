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
 * Cloudflare Workers AI 图片模型适配器（{@code @cf/black-forest-labs/flux-1-schnell} 走 JSON，
 * {@code @cf/black-forest-labs/flux-2-*} 走 multipart 表单）。
 *
 * <p>请求：{@code POST https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/run/{model}}，
 * Bearer Token；响应取 {@code result.image} 的 base64 图片。不重试，错误归一化为
 * {@code illustration_model_auth} / {@code illustration_model_rate_limit} / {@code illustration_model_upstream}。
 *
 * <p>出网用 JDK {@link HttpClient} 而不是 {@code intake.source.ApacheNewsTransport}：kernel 包按
 * {@code PackageBoundaryTest} 禁止依赖 intake，不能直接复用图源传输。构造器保留包内可见的桩传输接缝供单测注入。
 */
@Slf4j
@Component
public class CloudflareWorkersAiAdapter implements ImageModelAdapter {

    /** 厂商键，与模型定义文件的 {@code vendor} 一致。 */
    public static final String VENDOR = "cloudflare-workers-ai";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(120);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String accountId;
    private final String apiToken;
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
     * Spring 装配构造器：凭据来自配置或环境变量；任一为空时 {@link #configured()} 为 false。
     *
     * @param accountId Cloudflare 账号 ID，配置优先于 {@code CF_ACCOUNT_ID}
     * @param apiToken  Workers AI API Token，配置优先于 {@code CF_AI_TOKEN}
     */
    @Autowired
    public CloudflareWorkersAiAdapter(
        @Value("${heron.illustration.cloudflare-account-id:${CF_ACCOUNT_ID:}}") String accountId,
        @Value("${heron.illustration.cloudflare-api-token:${CF_AI_TOKEN:}}") String apiToken) {
        this(accountId, apiToken, httpTransport());
    }

    /** 单测构造器：注入桩传输，避免真实出网。 */
    CloudflareWorkersAiAdapter(String accountId, String apiToken, Transport transport) {
        this.accountId = accountId == null ? "" : accountId.strip();
        this.apiToken = apiToken == null ? "" : apiToken.strip();
        this.transport = transport;
    }

    @Override
    public String vendor() {
        return VENDOR;
    }

    @Override
    public boolean configured() {
        return !accountId.isEmpty() && !apiToken.isEmpty();
    }

    @Override
    public Set<String> supportedOutputFormats() {
        return Set.of("jpeg");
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
     * 生成图片：FLUX.1 schnell 发 JSON {@code prompt} 与可选 {@code steps}；FLUX.2 发 multipart
     * {@code prompt} + 固定 1024×1024。
     *
     * @throws HeronBusinessException 503 {@code illustration_model_unavailable} 未配置凭据；
     *         502 {@code illustration_model_auth} 401/403；
     *         429 {@code illustration_model_rate_limit} 429 或返回含 rate limit 语义；
     *         502 {@code illustration_model_upstream} 其他上游/解析/网络错误
     */
    @Override
    public ImageModelResult generate(ImageModelRequest request) {
        if (!configured()) {
            throw new HeronBusinessException(503, "illustration_model_unavailable",
                "Cloudflare Workers AI 未配置（vendor=" + VENDOR + " modelId=" + request.modelId() + "）");
        }
        String model = Objects.toString(request.model(), "").strip();
        if (model.isEmpty()) {
            throw failure(request, 502, "upstream", "illustration_model_upstream", "缺少厂商模型名", null);
        }
        String baseUrl = trimTrailingSlashes(request.baseUrl());
        if (baseUrl.isEmpty()) {
            throw failure(request, 502, "upstream", "illustration_model_upstream", "模型定义缺少 baseUrl", null);
        }
        String url = baseUrl + "/accounts/" + accountId + "/ai/run/" + model;
        String prompt = request.prompt() == null ? "" : request.prompt();
        Map<String, String> headers;
        String bodyPayload;
        if (model.startsWith("@cf/black-forest-labs/flux-2")) {
            // FLUX.2 系（klein/dev）要求 multipart 表单，字段 prompt/width/height；尺寸从模型 defaults.size 读取，缺省 1024×1024。
            String[] dims = parseDimensions(request.size());
            String boundary = "----ruoyi-illustration-" + Long.toHexString(System.nanoTime());
            headers = Map.of(
                "Authorization", "Bearer " + apiToken,
                "Content-Type", "multipart/form-data; boundary=" + boundary);
            bodyPayload = multipart(boundary, prompt, dims[0], dims[1]);
        } else {
            ObjectNode payload = JSON.createObjectNode();
            payload.put("prompt", prompt);
            if (request.steps() != null) {
                payload.put("steps", request.steps());
            }
            headers = Map.of(
                "Authorization", "Bearer " + apiToken,
                "Content-Type", "application/json");
            bodyPayload = payload.toString();
        }
        Response response;
        try {
            response = transport.send(url, headers, bodyPayload);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure(request, 502, "interrupted", "illustration_model_upstream", "请求被中断", e);
        } catch (IOException | RuntimeException e) {
            String detail = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
            throw failure(request, 502, "network", "illustration_model_upstream", detail, e);
        }
        Integer status = response.status();
        String body = response.body() == null ? "" : response.body();
        JsonNode root;
        try {
            root = JSON.readTree(body);
        } catch (RuntimeException e) {
            root = null;
        }
        String errors = root == null ? "" : errorMessages(root);
        if (status == 401 || status == 403) {
            throw failure(request, 502, "auth", "illustration_model_auth",
                "HTTP " + status + errorSuffix(errors), null);
        }
        if (status == 429 || isRateLimit(errors)) {
            throw failure(request, 429, "rate_limit", "illustration_model_rate_limit",
                "HTTP " + status + errorSuffix(errors), null);
        }
        if (root == null) {
            throw failure(request, 502, "upstream", "illustration_model_upstream",
                "HTTP " + status + " 响应无法解析为 JSON", null);
        }
        if (status / 100 != 2 || !root.path("success").asBoolean(false)) {
            String detail = errors.isBlank() ? "HTTP " + status + " 未返回 success=true" : errors;
            throw failure(request, 502, "upstream", "illustration_model_upstream", detail, null);
        }
        String encoded = root.path("result").path("image").asString("");
        if (encoded.isBlank()) {
            throw failure(request, 502, "upstream", "illustration_model_upstream", "响应缺少 result.image", null);
        }
        String mediaType = "image/jpeg";
        String base64 = encoded.strip();
        if (base64.startsWith("data:")) {
            int comma = base64.indexOf(',');
            if (comma < 0) {
                throw failure(request, 502, "upstream", "illustration_model_upstream", "result.image 的 data URL 不完整", null);
            }
            String meta = base64.substring("data:".length(), comma);
            int semicolon = meta.indexOf(';');
            if (semicolon > 0) {
                mediaType = meta.substring(0, semicolon).strip();
            }
            base64 = base64.substring(comma + 1).strip();
        }
        byte[] image;
        try {
            image = Base64.getDecoder().decode(base64.replaceAll("\\s+", ""));
        } catch (IllegalArgumentException e) {
            throw failure(request, 502, "upstream", "illustration_model_upstream", "result.image 无法 base64 解码", e);
        }
        if (image.length == 0) {
            throw failure(request, 502, "upstream", "illustration_model_upstream", "result.image 为空图片", null);
        }
        log.info("插画模型调用成功 vendor={} modelId={} model={} httpStatus={} bytes={}",
            VENDOR, request.modelId(), model, status, image.length);
        // FLUX.1 schnell 不接受 seed 输入；结果原样回传请求 seed 供溯源，未指定则为 null。
        return new ImageModelResult(image, mediaType, request.modelId(), model, request.seed());
    }

    /** 解析 {@code WIDTHxHEIGHT} 尺寸，缺省或非法时回落 {@code 1024×1024}。 */
    private static String[] parseDimensions(String size) {
        if (size != null) {
            String[] parts = size.strip().split("x", -1);
            if (parts.length == 2 && !parts[0].isEmpty() && !parts[1].isEmpty()) {
                return parts;
            }
        }
        return new String[] {"1024", "1024"};
    }

    /** FLUX.2 multipart 表单：prompt + width/height。 */
    private static String multipart(String boundary, String prompt, String width, String height) {
        return "--" + boundary + "\r\n"
            + "Content-Disposition: form-data; name=\"prompt\"\r\n\r\n"
            + prompt + "\r\n"
            + "--" + boundary + "\r\n"
            + "Content-Disposition: form-data; name=\"width\"\r\n\r\n" + width + "\r\n"
            + "--" + boundary + "\r\n"
            + "Content-Disposition: form-data; name=\"height\"\r\n\r\n" + height + "\r\n"
            + "--" + boundary + "--\r\n";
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

    private static String errorMessages(JsonNode root) {
        JsonNode errors = root.path("errors");
        if (!errors.isArray()) return "";
        StringBuilder joined = new StringBuilder();
        for (JsonNode error : errors) {
            String message = error.path("message").asString("").strip();
            if (message.isEmpty()) continue;
            if (!joined.isEmpty()) joined.append("; ");
            joined.append(message);
        }
        return joined.toString();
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
        String message = "Cloudflare Workers AI 调用失败（vendor=" + VENDOR + " modelId=" + request.modelId()
            + " " + kind + "）：" + detail;
        return new HeronBusinessException(status, code, message, cause);
    }
}
