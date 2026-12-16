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
 * 智谱 BigModel 图片模型适配器（OpenAI 兼容 {@code POST {baseUrl}/images/generations}）。
 *
 * <p>请求：{@code {"model":"cogview-3-flash","prompt":"...","size":"1024x1024"}}，Bearer API Key；
 * 响应只回图片地址 {@code data[0].url}，由本适配器再下载一次取字节。智谱免费档会在图片右下角
 * 加官方水印（地址域名含 {@code watermark}），模型 JSON 的 {@code capabilities.builtInWatermark}
 * 必须如实声明，供选型与溯源判断。
 *
 * <p>不重试，错误归一化为 {@code illustration_model_auth} / {@code illustration_model_rate_limit} /
 * {@code illustration_model_upstream}；出网接缝见 {@link ImageModelHttp}。
 */
@Slf4j
@Component
public class ZhipuImageAdapter implements ImageModelAdapter {

    /** 厂商键，与模型定义文件的 {@code vendor} 一致。 */
    public static final String VENDOR = "zhipu";

    private final String apiKey;
    private final ImageModelHttp.Transport transport;
    private final ImageModelHttp.Downloader downloader;

    /**
     * Spring 装配构造器：Key 来自配置或 {@code ZHIPU_API_KEY}。
     *
     * @param apiKey 智谱开放平台 API Key
     */
    @Autowired
    public ZhipuImageAdapter(@Value("${heron.illustration.zhipu-api-key:${ZHIPU_API_KEY:}}") String apiKey) {
        this(apiKey, ImageModelHttp.jdkTransport(), ImageModelHttp.jdkDownloader());
    }

    /** 单测构造器：注入桩传输与桩下载，避免真实出网。 */
    ZhipuImageAdapter(String apiKey, ImageModelHttp.Transport transport, ImageModelHttp.Downloader downloader) {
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
     * 生成并下载一张图片。
     *
     * @throws HeronBusinessException 503 {@code illustration_model_unavailable} 未配置 Key；
     *         502 {@code illustration_model_auth} 401/403；
     *         429 {@code illustration_model_rate_limit} 429 或限流语义；
     *         502 {@code illustration_model_upstream} 其他上游、解析、下载或网络错误
     */
    @Override
    public ImageModelResult generate(ImageModelRequest request) {
        if (!configured()) {
            throw new HeronBusinessException(503, "illustration_model_unavailable",
                "智谱 BigModel 未配置（vendor=" + VENDOR + " modelId=" + request.modelId() + "）");
        }
        String baseUrl = trimTrailingSlashes(request.baseUrl());
        String model = Objects.toString(request.model(), "").strip();
        if (baseUrl.isEmpty() || model.isEmpty()) {
            throw ImageModelHttp.failure(VENDOR, request.modelId(), 502, "upstream",
                "illustration_model_upstream", "缺少 baseUrl 或厂商模型名", null);
        }
        ObjectNode payload = ImageModelHttp.JSON.createObjectNode();
        payload.put("model", model);
        payload.put("prompt", request.prompt() == null ? "" : request.prompt());
        if (request.size() != null && !request.size().isBlank()) {
            payload.put("size", request.size().strip());
        }
        Map<String, String> headers = Map.of(
            "Authorization", "Bearer " + apiKey,
            "Content-Type", "application/json");
        ImageModelHttp.Response response = ImageModelHttp.send(VENDOR, request.modelId(), transport,
            baseUrl + "/images/generations", headers, payload.toString());
        int status = response.status();
        String body = response.body() == null ? "" : response.body();
        JsonNode root;
        try {
            root = ImageModelHttp.JSON.readTree(body);
        } catch (RuntimeException e) {
            root = null;
        }
        String error = root == null ? "" : errorMessage(root);
        if (status == 401 || status == 403) {
            throw ImageModelHttp.failure(VENDOR, request.modelId(), 502, "auth", "illustration_model_auth",
                "HTTP " + status + ImageModelHttp.errorSuffix(error), null);
        }
        if (status == 429 || ImageModelHttp.isRateLimit(error)) {
            throw ImageModelHttp.failure(VENDOR, request.modelId(), 429, "rate_limit",
                "illustration_model_rate_limit", "HTTP " + status + ImageModelHttp.errorSuffix(error), null);
        }
        if (root == null) {
            throw ImageModelHttp.failure(VENDOR, request.modelId(), 502, "upstream",
                "illustration_model_upstream", "HTTP " + status + " 响应无法解析为 JSON", null);
        }
        if (status / 100 != 2) {
            throw ImageModelHttp.failure(VENDOR, request.modelId(), 502, "upstream", "illustration_model_upstream",
                error.isBlank() ? "HTTP " + status : error, null);
        }
        String url = root.path("data").path(0).path("url").asString("").strip();
        if (url.isEmpty()) {
            throw ImageModelHttp.failure(VENDOR, request.modelId(), 502, "upstream", "illustration_model_upstream",
                error.isBlank() ? "响应缺少 data[0].url" : error, null);
        }
        ImageModelHttp.Downloaded image = ImageModelHttp.download(VENDOR, request.modelId(), downloader, url);
        String mediaType = ImageModelHttp.mediaType(image.mediaType(), url);
        log.info("插画模型调用成功 vendor={} modelId={} model={} httpStatus={} bytes={} mediaType={}",
            VENDOR, request.modelId(), model, status, image.bytes().length, mediaType);
        // 智谱图片接口不接受 seed；结果原样回传请求 seed 供溯源。
        return new ImageModelResult(image.bytes(), mediaType, request.modelId(), model, request.seed());
    }

    private static String errorMessage(JsonNode root) {
        String message = root.path("error").path("message").asString("").strip();
        return message.isEmpty() ? root.path("message").asString("").strip() : message;
    }

    private static String trimTrailingSlashes(String value) {
        String s = value == null ? "" : value.strip();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }
}
