package org.dromara.heron.kernel.illustration.model;

import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 魔搭 ModelScope 图片模型适配器（异步 API-Inference：提交 → 轮询 → 下载）。
 *
 * <p>流程：POST {@code {baseUrl}/images/generations} + {@code X-ModelScope-Async-Mode: true}
 * 拿到 {@code task_id}；GET {@code {baseUrl}/tasks/{task_id}}（带
 * {@code X-ModelScope-Task-Type: image_generation}）轮询直到 {@code SUCCEED/FAILED}；成功后从
 * {@code output_images[0]} 下载图片字节。魔搭只在免费额度内可用，结果地址短暂有效，拿到后立刻下载。
 *
 * <p>不做业务级重试（限流/5xx 由网关熔断退避统一处理）；网络超时或中断归一化为
 * {@code illustration_model_upstream}，轮询超时同码。出网接缝见 {@link ImageModelHttp}。
 */
@Slf4j
@Component
public class ModelScopeImageAdapter implements ImageModelAdapter {

    /** 厂商键，与模型定义文件的 {@code vendor} 一致。 */
    public static final String VENDOR = "modelscope";
    /** 最多轮询 2 分钟：Turbo 实测约 10 秒出图，预留排队余量。 */
    private static final int POLL_MAX_ATTEMPTS = 24;
    private static final long POLL_INTERVAL_MS = 5000;

    private final String apiKey;
    private final ImageModelHttp.Transport transport;
    private final ImageModelHttp.Downloader downloader;

    /**
     * Spring 装配构造器：Token 来自配置或 {@code MODELSCOPE_API_KEY}。
     *
     * @param apiKey ModelScope 访问令牌
     */
    @Autowired
    public ModelScopeImageAdapter(
        @Value("${heron.illustration.modelscope-api-key:${MODELSCOPE_API_KEY:}}") String apiKey) {
        this(apiKey, ImageModelHttp.jdkTransport(), ImageModelHttp.jdkDownloader());
    }

    /** 单测构造器：注入桩传输与桩下载，避免真实出网与 sleep。 */
    ModelScopeImageAdapter(String apiKey, ImageModelHttp.Transport transport, ImageModelHttp.Downloader downloader) {
        this.apiKey = apiKey == null ? "" : apiKey.strip();
        this.transport = transport;
        this.downloader = downloader;
    }

    @Override
    public String vendor() {
        return VENDOR;
    }

    @Override
    public boolean configured() {
        return !apiKey.isEmpty();
    }

    @Override
    public Set<String> supportedOutputFormats() {
        return Set.of("jpeg", "png");
    }

    /**
     * 提交异步生图任务并轮询到结果。
     *
     * @throws HeronBusinessException 503 {@code illustration_model_unavailable} 未配置 Key；
     *         502 {@code illustration_model_auth} 401/403；
     *         429 {@code illustration_model_rate_limit} 429 或限流语义；
     *         502 {@code illustration_model_upstream} 其他上游、超时、解析、下载或网络错误
     */
    @Override
    public ImageModelResult generate(ImageModelRequest request) {
        if (!configured()) {
            throw new HeronBusinessException(503, "illustration_model_unavailable",
                "魔搭 ModelScope 未配置（vendor=" + VENDOR + " modelId=" + request.modelId() + "）");
        }
        String baseUrl = trimTrailingSlashes(request.baseUrl());
        String model = Objects.toString(request.model(), "").strip();
        if (baseUrl.isEmpty() || model.isEmpty()) {
            throw ImageModelHttp.failure(VENDOR, request.modelId(), 502, "upstream",
                "illustration_model_upstream", "缺少 baseUrl 或厂商模型名", null);
        }
        String taskId = submit(baseUrl, model, request);
        String imageUrl = pollUntilDone(baseUrl, request.modelId(), taskId);
        ImageModelHttp.Downloaded image = ImageModelHttp.download(VENDOR, request.modelId(), downloader, imageUrl);
        String mediaType = ImageModelHttp.mediaType(image.mediaType(), imageUrl);
        log.info("插画模型调用成功 vendor={} modelId={} model={} bytes={} mediaType={} taskId={}",
            VENDOR, request.modelId(), model, image.bytes().length, mediaType, taskId);
        // 魔搭图片接口不接受 seed；结果原样回传请求 seed 供溯源。
        return new ImageModelResult(image.bytes(), mediaType, request.modelId(), model, request.seed());
    }

    private String submit(String baseUrl, String model, ImageModelRequest request) {
        ObjectNode payload = ImageModelHttp.JSON.createObjectNode();
        payload.put("model", model);
        payload.put("prompt", request.prompt() == null ? "" : request.prompt());
        Map<String, String> headers = Map.of(
            "Authorization", "Bearer " + apiKey,
            "Content-Type", "application/json",
            "X-ModelScope-Async-Mode", "true");
        ImageModelHttp.Response response = ImageModelHttp.send(VENDOR, request.modelId(), transport,
            baseUrl + "/images/generations", headers, payload.toString());
        JsonNode root = parse(response, request.modelId(), "提交任务");
        String taskId = root.path("task_id").asString("").strip();
        if (taskId.isEmpty()) {
            throw ImageModelHttp.failure(VENDOR, request.modelId(), 502, "upstream",
                "illustration_model_upstream", "提交任务未返回 task_id", null);
        }
        return taskId;
    }

    private String pollUntilDone(String baseUrl, String modelId, String taskId) {
        Map<String, String> headers = Map.of(
            "Authorization", "Bearer " + apiKey,
            "X-ModelScope-Task-Type", "image_generation");
        String url = baseUrl + "/tasks/" + taskId;
        for (int i = 0; i < POLL_MAX_ATTEMPTS; i++) {
            ImageModelHttp.Response response = ImageModelHttp.send(VENDOR, modelId, transport, url, headers, null);
            JsonNode root = parse(response, modelId, "查询任务");
            String status = root.path("task_status").asString("").strip();
            if ("SUCCEED".equals(status)) {
                String imageUrl = root.path("output_images").path(0).asString("").strip();
                if (imageUrl.isEmpty()) {
                    throw ImageModelHttp.failure(VENDOR, modelId, 502, "upstream",
                        "illustration_model_upstream", "任务成功但 output_images 为空", null);
                }
                return imageUrl;
            }
            if ("FAILED".equals(status)) {
                String message = root.path("errors").path("message").asString("").strip();
                throw ImageModelHttp.failure(VENDOR, modelId, 502, "upstream",
                    "illustration_model_upstream", message.isEmpty() ? "任务失败" : "任务失败：" + message, null);
            }
            sleep(modelId, i);
        }
        throw ImageModelHttp.failure(VENDOR, modelId, 502, "upstream",
            "illustration_model_upstream", "任务轮询超时 taskId=" + taskId, null);
    }

    private JsonNode parse(ImageModelHttp.Response response, String modelId, String action) {
        int status = response.status();
        String body = response.body() == null ? "" : response.body();
        JsonNode root;
        try {
            root = ImageModelHttp.JSON.readTree(body);
        } catch (RuntimeException e) {
            root = null;
        }
        String error = root == null ? "" : root.path("errors").path("message").asString("").strip();
        if (error.isEmpty() && root != null) {
            error = root.path("message").asString("").strip();
        }
        if (status == 401 || status == 403) {
            throw ImageModelHttp.failure(VENDOR, modelId, 502, "auth", "illustration_model_auth",
                action + " HTTP " + status + ImageModelHttp.errorSuffix(error), null);
        }
        if (status == 429 || ImageModelHttp.isRateLimit(error)) {
            throw ImageModelHttp.failure(VENDOR, modelId, 429, "rate_limit",
                "illustration_model_rate_limit", action + " HTTP " + status + ImageModelHttp.errorSuffix(error), null);
        }
        if (root == null) {
            throw ImageModelHttp.failure(VENDOR, modelId, 502, "upstream",
                "illustration_model_upstream", action + " HTTP " + status + " 响应无法解析为 JSON", null);
        }
        if (status / 100 != 2) {
            throw ImageModelHttp.failure(VENDOR, modelId, 502, "upstream", "illustration_model_upstream",
                action + " " + (error.isBlank() ? "HTTP " + status : error), null);
        }
        return root;
    }

    private void sleep(String modelId, int attempt) {
        if (attempt + 1 >= POLL_MAX_ATTEMPTS) {
            return;
        }
        try {
            Thread.sleep(POLL_INTERVAL_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ImageModelHttp.failure(VENDOR, modelId, 502, "interrupted",
                "illustration_model_upstream", "任务轮询被中断", e);
        }
    }

    private static String trimTrailingSlashes(String value) {
        String s = value == null ? "" : value.strip();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }
}
