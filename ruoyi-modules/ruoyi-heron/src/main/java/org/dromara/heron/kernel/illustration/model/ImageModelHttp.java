package org.dromara.heron.kernel.illustration.model;

import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;

/**
 * 插画厂商适配器共用的出网接缝：统一超时、文本请求与图片下载，并把网络/中断异常归一化为
 * {@code illustration_model_upstream}。
 *
 * <p>新增厂商只实现 {@link ImageModelAdapter}，请求形状差异留在各自适配器里；这里只收口
 * 「怎么发请求、怎么把 URL 换成图片字节、怎么把异常翻译成业务错误码」三件重复的事。
 */
@Slf4j
final class ImageModelHttp {

    static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(120);
    private static final Duration DOWNLOAD_TIMEOUT = Duration.ofSeconds(60);

    private ImageModelHttp() {
    }

    /** 文本响应接缝：{@code body} 为 null 表示 GET。 */
    @FunctionalInterface
    interface Transport {
        /**
         * 发送一次请求。
         *
         * @param url     完整地址
         * @param headers 请求头
         * @param body    JSON 请求体；null 表示 GET
         * @return HTTP 状态码与响应体文本
         */
        Response send(String url, Map<String, String> headers, String body) throws IOException, InterruptedException;
    }

    /** 桩传输的简化响应，不依赖 HttpResponse 的构造细节。 */
    record Response(int status, String body) { }

    /** 图片下载接缝：厂商只回图片地址时用它按地址取字节。 */
    @FunctionalInterface
    interface Downloader {
        /**
         * 下载一张图片。
         *
         * @param url 图片地址
         * @return 图片字节与响应头里的媒体类型
         */
        Downloaded get(String url) throws IOException, InterruptedException;
    }

    /** 下载结果：字节与媒体类型（可能为空）。 */
    record Downloaded(byte[] bytes, String mediaType) { }

    /** 默认文本传输：JDK {@link HttpClient}。kernel 包按 {@code PackageBoundaryTest} 禁止依赖 intake。 */
    static Transport jdkTransport() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
        return (url, headers, body) -> {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).timeout(REQUEST_TIMEOUT);
            if (body == null) {
                builder.GET();
            } else {
                builder.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
            }
            headers.forEach(builder::header);
            HttpResponse<String> response = client.send(builder.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return new Response(response.statusCode(), response.body());
        };
    }

    /** 默认图片下载：跟随重定向，只取字节与 Content-Type。 */
    static Downloader jdkDownloader() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL).build();
        return url -> {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(DOWNLOAD_TIMEOUT).GET().build();
            HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            return new Downloaded(response.body(),
                response.headers().firstValue("Content-Type").orElse(""));
        };
    }

    /**
     * 发一次文本请求并把网络异常归一化。
     *
     * @throws HeronBusinessException 502 {@code illustration_model_upstream} 网络失败或被中断
     */
    static Response send(String vendor, String modelId, Transport transport, String url,
                         Map<String, String> headers, String body) {
        try {
            return transport.send(url, headers, body);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure(vendor, modelId, 502, "interrupted", "illustration_model_upstream", "请求被中断", e);
        } catch (IOException | RuntimeException e) {
            throw failure(vendor, modelId, 502, "network", "illustration_model_upstream", detail(e), e);
        }
    }

    /**
     * 按地址下载图片并把网络异常归一化。
     *
     * @throws HeronBusinessException 502 {@code illustration_model_upstream} 下载失败、被中断或响应为空
     */
    static Downloaded download(String vendor, String modelId, Downloader downloader, String url) {
        Downloaded downloaded;
        try {
            downloaded = downloader.get(url);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure(vendor, modelId, 502, "interrupted", "illustration_model_upstream", "图片下载被中断", e);
        } catch (IOException | RuntimeException e) {
            throw failure(vendor, modelId, 502, "network", "illustration_model_upstream", "图片下载失败：" + detail(e), e);
        }
        if (downloaded == null || downloaded.bytes() == null || downloaded.bytes().length == 0) {
            throw failure(vendor, modelId, 502, "upstream", "illustration_model_upstream", "图片下载为空", null);
        }
        return downloaded;
    }

    /** mediaType 为空时按扩展名兜底：{@code .png} 用 image/png，其余按 image/jpeg。 */
    static String mediaType(String mediaType, String url) {
        String value = mediaType == null ? "" : mediaType.strip().toLowerCase(Locale.ROOT);
        if (value.startsWith("image/")) {
            return value;
        }
        String lowerUrl = url == null ? "" : url.toLowerCase(Locale.ROOT);
        return lowerUrl.contains(".png") ? "image/png" : "image/jpeg";
    }

    /** 限流语义：状态 429 或错误文本里出现 rate limit / too many requests。 */
    static boolean isRateLimit(String text) {
        String lower = text == null ? "" : text.toLowerCase(Locale.ROOT);
        return lower.contains("rate limit") || lower.contains("rate-limit") || lower.contains("too many requests");
    }

    /** 错误信息后缀：非空时以中文冒号接在定位文案后。 */
    static String errorSuffix(String errors) {
        return errors == null || errors.isBlank() ? "" : "：" + errors;
    }

    /** 组装并记录一条归一化失败。 */
    static HeronBusinessException failure(String vendor, String modelId, int status, String kind, String code,
                                          String detail, Throwable cause) {
        log.warn("插画模型调用失败 vendor={} modelId={} kind={} code={} status={} detail={}",
            vendor, modelId, kind, code, status, detail);
        String message = "插画模型调用失败（vendor=" + vendor + " modelId=" + modelId + " " + kind + "）：" + detail;
        return new HeronBusinessException(status, code, message, cause);
    }

    private static String detail(Exception e) {
        return e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
    }
}
