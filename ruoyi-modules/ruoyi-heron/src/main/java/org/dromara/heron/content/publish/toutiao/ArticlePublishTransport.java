package org.dromara.heron.content.publish.toutiao;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.config.properties.ArticlePublishProperties;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.content.article.v2.ArticleDocument;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.MediaAsset;
import org.dromara.heron.domain.MediaAssetLicensePolicy;
import org.dromara.heron.persistence.mapper.MediaAssetMapper;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** 仅负责把冻结文档交给已授权的头条浏览器 worker；状态判断在发布服务。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ArticlePublishTransport {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> OUTCOMES = Set.of("failed", "need_reauth", "unknown", "submitted", "published");
    private final ArticlePublishProperties publish;
    private final HeronProductionProperties production;
    private final MediaAssetMapper assets;

    /** 提交前的纯检查；不产生任何外部副作用。 */
    public void preflight(String account) {
        requireAuthorizedProfile(account);
    }

    public Result submit(long attemptId, String account, String title, String payloadHash,
                         ArticleDocument document, boolean inspect) {
        requireAuthorizedProfile(account);
        Path dir = null;
        Process process = null;
        try {
            dir = Files.createTempDirectory("heron-article-publish-");
            Path request = dir.resolve("request.json");
            Path output = dir.resolve("result.json");
            var job = JSON.createObjectNode().put("attemptId", Long.toString(attemptId))
                .put("account", account).put("bundleSha256", payloadHash).put("title", title)
                .put("sourceUrl", document.sources().isEmpty() ? "" : document.sources().getFirst().url())
                .put("mode", inspect ? "inspect" : "publish");
            if (!inspect) {
                Files.createDirectory(dir.resolve("images"));
                Map<String, String> files = new LinkedHashMap<>();
                var body = job.putArray("paragraphs");
                int imageCount = 0;
                for (ArticleDocument.ArticleBlock block : document.bodyBlocks()) {
                    var paragraph = body.addObject().put("text", block.text());
                    ArticleDocument.ArticleVisual visual = block.visualId() == null ? null
                        : document.visuals().stream().filter(v -> v.visualId().equals(block.visualId())).findFirst().orElse(null);
                    if (visual == null || !visual.hasAsset()) continue;
                    String file = download(visual.assetId(), dir.resolve("images"), files);
                    imageCount++;
                    var image = paragraph.putObject("image").put("file", file)
                        .put("caption", visual.caption());
                    image.putArray("links");
                }
                ArticleDocument.ArticleVisual cover = document.cover();
                if (cover == null || !cover.hasAsset()) {
                    throw new HeronBusinessException(409, "article_publish_cover", "发布前缺少有许可的封面素材");
                }
                job.put("coverFile", download(cover.assetId(), dir.resolve("images"), files));
                if (imageCount < 3) {
                    throw new HeronBusinessException(409, "article_publish_images", "头条图文至少需要三张正文图");
                }
            }
            Files.writeString(request, job.toString(), StandardCharsets.UTF_8);
            process = new ProcessBuilder(production.getNode(), Path.of(publish.getScript()).toAbsolutePath().toString(),
                request.toString(), Path.of(publish.getBrowserProfileConfig()).toAbsolutePath().toString())
                .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(output.toFile()).start();
            if (!process.waitFor(publish.getRequestTimeoutSeconds(), TimeUnit.SECONDS)
                || process.exitValue() != 0 || Files.size(output) > 8192) throw unavailable();
            return checked(attemptId, account, payloadHash, JSON.readTree(Files.readString(output, StandardCharsets.UTF_8)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (IOException e) {
            throw unavailable();
        } finally {
            if (process != null && process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
            if (dir != null) cleanup(dir);
        }
    }

    private String download(String assetId, Path imageDir, Map<String, String> files) throws IOException {
        String cached = files.get(assetId);
        if (cached != null) return cached;
        long id;
        try {
            id = Long.parseLong(assetId);
        } catch (NumberFormatException e) {
            throw new HeronBusinessException(409, "article_publish_asset", "图片素材 ID 不合法");
        }
        MediaAsset asset = assets.selectById(id);
        if (asset == null || !MediaAssetLicensePolicy.isAllowed(asset.getLicenseCode())
            || asset.getOssUrl() == null || asset.getOssUrl().isBlank()) {
            throw new HeronBusinessException(409, "article_publish_asset", "图片素材不存在、许可不明或缺少可读地址");
        }
        String suffix = asset.getMediaType() != null && asset.getMediaType().contains("png") ? ".png" : ".jpg";
        String name = "images/" + id + suffix;
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(asset.getOssUrl()))
            .timeout(Duration.ofSeconds(30)).GET().build();
        HttpResponse<byte[]> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("图片下载中断", e);
        }
        if (response.statusCode() != 200 || response.body().length == 0
            || response.body().length > publish.getMaxImageBytes()) {
            throw new HeronBusinessException(409, "article_publish_asset", "图片素材下载失败或超过体积上限");
        }
        Files.write(imageDir.resolve(id + suffix), response.body());
        files.put(assetId, name);
        return name;
    }

    private void requireAuthorizedProfile(String account) {
        if (!publish.isLiveEnabled()) {
            throw new HeronBusinessException(503, "article_publish_live_disabled", "真实发布开关未开启");
        }
        if (!publish.getAllowedAccounts().contains(account)) {
            throw new HeronBusinessException(403, "article_publish_account_not_allowed", "账号不在发布白名单");
        }
        Path path = publish.getBrowserProfileConfig() == null ? null : Path.of(publish.getBrowserProfileConfig());
        try {
            if (path == null || !Files.isRegularFile(path) || Files.size(path) > 32768
                || !Files.isRegularFile(Path.of(publish.getScript()))) throw unavailable();
            var cfg = JSON.readTree(Files.readAllBytes(path));
            if (!cfg.path("approved").asBoolean(false) || !cfg.path("takedownVerified").asBoolean(false)
                || cfg.path("authorizationRef").asString("").isBlank()
                || !account.equals(cfg.path("account").asString(""))) throw unavailable();
        } catch (IOException e) {
            throw unavailable();
        }
    }

    private static Result checked(long attemptId, String account, String payloadHash, JsonNode response) {
        String status = response.path("status").asString("");
        String url = response.path("url").asString("");
        if (!Long.toString(attemptId).equals(response.path("attemptId").asString(""))
            || !account.equals(response.path("account").asString(""))
            || !payloadHash.equals(response.path("bundleSha256").asString(""))
            || !OUTCOMES.contains(status)
            || ("published".equals(status) ? !officialArticle(url) : !url.isEmpty())) throw unavailable();
        String code = response.path("code").asString("");
        if (!code.isEmpty() && !code.matches("[a-z_]{1,48}")) throw unavailable();
        return new Result(status, url.isBlank() ? null : url, code.isBlank() ? null : code, response.toString());
    }

    private static boolean officialArticle(String raw) {
        try {
            URI url = URI.create(raw);
            return "https".equals(url.getScheme()) && "www.toutiao.com".equals(url.getHost()) && url.getPort() == -1
                && url.getUserInfo() == null && url.getRawQuery() == null && url.getRawFragment() == null
                && url.getRawPath().matches("/article/[1-9][0-9]{7,24}/?");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static void cleanup(Path directory) {
        try (var walk = Files.walk(directory)) {
            for (Path path : walk.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        } catch (IOException e) {
            log.warn("图文发布临时目录清理失败: {}", e.getClass().getSimpleName());
        }
    }

    private static HeronBusinessException unavailable() {
        return new HeronBusinessException(503, "toutiao_worker_unverified", "头条账号许可、浏览器执行或本次官方回执不可确认");
    }

    public record Result(String status, String url, String code, String receiptJson) {
    }
}
