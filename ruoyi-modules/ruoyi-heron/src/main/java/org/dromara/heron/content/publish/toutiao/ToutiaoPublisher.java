package org.dromara.heron.content.publish.toutiao;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.config.properties.ArticlePublishProperties;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.content.article.ArticleImageSources;
import org.dromara.heron.content.article.ArticleSandboxPublisher;
import org.dromara.heron.content.article.v2.ArticleDocument;
import org.dromara.heron.domain.HeronArticleAutoRun;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.MediaAsset;
import org.dromara.heron.domain.MediaAssetLicensePolicy;
import org.dromara.heron.persistence.mapper.MediaAssetMapper;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 头条图文唯一发布出口：手动、自动、对账都走这里。
 *
 * <p>只负责组装 job、调用独立 Node worker、校验官方回执；账号状态、审批、队列和租约不在本类。
 * 这里的 publishAccount 是平台发布账号别名，不是登录 Heron 的系统用户。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ToutiaoPublisher {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> OUTCOMES = Set.of("failed", "need_reauth", "unknown", "submitted", "published");
    private final ArticlePublishProperties publish;
    private final HeronProductionProperties production;
    private final MediaAssetMapper assets;

    /** 不启动浏览器的账号/profile 检查；对账只调用这一层，不受 live 开关影响。 */
    public void requireProfile(String publishAccount) {
        Path profile = publish.getBrowserProfileConfig() == null ? null : Path.of(publish.getBrowserProfileConfig());
        Path script = publish.getScript() == null ? null : Path.of(publish.getScript());
        try {
            if (profile == null || !Files.isRegularFile(profile) || Files.size(profile) > 32768
                || script == null || !Files.isRegularFile(script)
                || profile.toRealPath().startsWith(Path.of("").toAbsolutePath().toRealPath())) {
                throw unavailable();
            }
            var cfg = JSON.readTree(Files.readAllBytes(profile));
            if (cfg.path("stop").asBoolean(false)) {
                throw new HeronBusinessException(409, "publish_stopped", "账号文件已设置 stop=true，拒绝启动发布");
            }
            if (!publishAccount.equals(cfg.path("account").asString(""))
                || cfg.path("expectedIdentity").asString("").isBlank()) {
                throw unavailable();
            }
        } catch (IOException e) {
            throw unavailable();
        }
    }

    /** 真实发布准入：手动出口必须显式开启 live 且账号在白名单；自动线的 live 闸在 ArticleAutoRunner。 */
    public void requireLiveProfile(String publishAccount) {
        if (!publish.isLiveEnabled()) {
            throw new HeronBusinessException(503, "article_publish_live_disabled", "真实发布开关未开启");
        }
        if (!publish.getAllowedAccounts().contains(publishAccount)) {
            throw new HeronBusinessException(403, "article_publish_account_not_allowed", "账号不在发布白名单");
        }
        requireProfile(publishAccount);
    }

    /** 手动发布/对账：从 V2 文档组装 job；inspect=true 时不下载图片、不点击发布。 */
    public Result submitDocument(long attemptId, String publishAccount, String title, String payloadHash,
                                 ArticleDocument document, boolean inspect) {
        requireProfile(publishAccount);
        Path dir = null;
        try {
            dir = Files.createTempDirectory("heron-article-publish-");
            var job = JSON.createObjectNode().put("attemptId", Long.toString(attemptId))
                .put("account", publishAccount).put("bundleSha256", payloadHash).put("title", title)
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
                    paragraph.putObject("image").put("file", file).put("caption", visual.caption()).putArray("links");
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
            return execute(dir, job, attemptId, publishAccount, payloadHash);
        } catch (IOException e) {
            throw unavailable();
        } finally {
            if (dir != null) cleanup(dir);
        }
    }

    /** 自动发布/对账：从冻结 ZIP 组装 job，与手动出口共用同一套超时、输出上限和回执校验。 */
    public Result submitBundle(HeronArticleAutoRun run, String snapshot, boolean inspect) {
        requireProfile(run.getAccount());
        if (!DigestUtil.sha256Hex(snapshot).equals(run.getContentSha256())) throw unavailable();
        Path dir = null;
        try {
            dir = Files.createTempDirectory("heron-toutiao-");
            var article = JSON.readTree(snapshot);
            var job = JSON.createObjectNode().put("attemptId", Long.toString(run.getId())).put("account", run.getAccount())
                .put("bundleSha256", run.getBundleSha256()).put("title", article.path("title").asString())
                .put("sourceUrl", run.getEvidenceUrl()).put("mode", inspect ? "inspect" : "publish");
            if (!inspect) {
                if (run.getArchive() == null || !DigestUtil.sha256Hex(run.getArchive()).equals(run.getBundleSha256())) {
                    throw unavailable();
                }
                var files = ArticleSandboxPublisher.unzip(run.getArchive());
                var manifest = JSON.readTree(files.get("assets.json"));
                var body = job.putArray("paragraphs");
                for (var p : article.path("paragraphs")) body.addObject().put("text", p.path("text").asString());
                Files.createDirectory(dir.resolve("images"));
                for (var asset : manifest.path("images")) {
                    String name = asset.path("file").asString();
                    Files.write(dir.resolve(name), files.get(name));
                    if (asset.path("cover").asBoolean()) job.put("coverFile", name);
                    if (!asset.has("paragraph")) continue;
                    int pos = asset.path("paragraph").asInt(0) - 1;
                    String provider = asset.path("provider").asString("");
                    boolean stock = "pexels".equals(provider) || "pixabay".equals(provider);
                    String credit = asset.path("caption").asString() + " · " + asset.path("attribution_text").asString();
                    if (!stock && !asset.path("title").asString("").isBlank()) credit += " · " + asset.path("title").asString();
                    var image = ((ObjectNode) body.get(pos)).putObject("image").put("file", name).put("caption", credit);
                    var links = image.putArray("links");
                    links.addObject().put("text", (stock ? "图片来源 " : "图片原页 ") + ArticleImageSources.sourceLabel(provider))
                        .put("href", asset.path("source_page_url").asString());
                    links.addObject().put("text", asset.path("license").asString()).put("href", asset.path("license_url").asString());
                    if (asset.hasNonNull("creator_url")) links.addObject()
                        .put("text", "pixabay".equals(provider) ? "作者" : "摄影师")
                        .put("href", asset.path("creator_url").asString());
                }
            }
            return execute(dir, job, run.getId(), run.getAccount(), run.getBundleSha256());
        } catch (IOException e) {
            throw unavailable();
        } finally {
            if (dir != null) cleanup(dir);
        }
    }

    /** 只读登录态检查：仅在人工触发或 bootstrap 后使用，不放进每个槽位。 */
    public Result verifySession(String publishAccount) {
        requireProfile(publishAccount);
        Path dir = null;
        Process process = null;
        try {
            dir = Files.createTempDirectory("heron-toutiao-verify-");
            Path request = dir.resolve("request.json");
            Path output = dir.resolve("result.json");
            Files.writeString(request, JSON.createObjectNode().put("account", publishAccount)
                .put("mode", "verify").toString(), StandardCharsets.UTF_8);
            process = new ProcessBuilder(production.getNode(), Path.of(publish.getScript()).toAbsolutePath().toString(),
                request.toString(), Path.of(publish.getBrowserProfileConfig()).toAbsolutePath().toString())
                .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(output.toFile()).start();
            if (!process.waitFor(publish.getRequestTimeoutSeconds(), TimeUnit.SECONDS)
                || process.exitValue() != 0 || Files.size(output) > 8192) {
                throw unavailable();
            }
            return checkedVerify(publishAccount, JSON.readTree(Files.readString(output, StandardCharsets.UTF_8)));
        } catch (IOException e) {
            throw unavailable();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } finally {
            if (process != null && process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
            if (dir != null) cleanup(dir);
        }
    }

    /**
     * 人工 bootstrap 登录：headed 浏览器等待运营在服务器桌面完成扫码/短信。
     * 只允许人工触发；成功后由 PublishSessionService generation+1。
     */
    public Result bootstrapLogin(String publishAccount) {
        requireProfile(publishAccount);
        Path loginScript = publish.getLoginScript() == null ? null : Path.of(publish.getLoginScript());
        if (loginScript == null || !Files.isRegularFile(loginScript)) throw unavailable();
        Process process = null;
        try {
            process = new ProcessBuilder(production.getNode(), loginScript.toAbsolutePath().toString(),
                Path.of(publish.getBrowserProfileConfig()).toAbsolutePath().toString(), publishAccount)
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (!process.waitFor(publish.getBootstrapTimeoutSeconds(), TimeUnit.SECONDS) || process.exitValue() != 0) {
                return new Result("need_reauth", null, "login_failed", "{}");
            }
            return new Result("verified", null, null, "{}");
        } catch (IOException e) {
            throw unavailable();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } finally {
            if (process != null && process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        }
    }

    public static Result checkedVerify(String publishAccount, JsonNode response) {
        String status = response.path("status").asString("");
        if (!Set.of("verified", "need_reauth", "failed").contains(status)
            || !publishAccount.equals(response.path("account").asString(""))) {
            throw unavailable();
        }
        String code = response.path("code").asString("");
        if (!code.isEmpty() && !code.matches("[a-z_]{1,48}")) throw unavailable();
        return new Result(status, null, code.isBlank() ? null : code, response.toString());
    }

    /** 只读回执校验；worker 返回的结构、官方链接和业务指纹必须全部对得上。 */
    public static Result checked(long attemptId, String publishAccount, String bundleSha, JsonNode response) {
        String status = response.path("status").asString("");
        String url = response.path("url").asString("");
        if (!Long.toString(attemptId).equals(response.path("attemptId").asString(""))
            || !publishAccount.equals(response.path("account").asString(""))
            || !bundleSha.equals(response.path("bundleSha256").asString(""))
            || !OUTCOMES.contains(status)
            || ("published".equals(status) ? !officialArticle(url) : !url.isEmpty())) {
            throw unavailable();
        }
        String code = response.path("code").asString("");
        if (!code.isEmpty() && !code.matches("[a-z_]{1,48}")) throw unavailable();
        return new Result(status, url.isBlank() ? null : url, code.isBlank() ? null : code, response.toString());
    }

    /** 自动槽位测试与旧调用兼容：把 run 的指纹展开到通用校验。 */
    public static Result checked(HeronArticleAutoRun run, JsonNode response) {
        return checked(run.getId(), run.getAccount(), run.getBundleSha256(), response);
    }

    private Result execute(Path dir, ObjectNode job, long attemptId, String publishAccount, String bundleSha)
        throws IOException {
        Path request = dir.resolve("request.json");
        Path output = dir.resolve("result.json");
        Files.writeString(request, job.toString(), StandardCharsets.UTF_8);
        Process process = null;
        try {
            process = new ProcessBuilder(production.getNode(), Path.of(publish.getScript()).toAbsolutePath().toString(),
                request.toString(), Path.of(publish.getBrowserProfileConfig()).toAbsolutePath().toString())
                .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(output.toFile()).start();
            if (!process.waitFor(publish.getRequestTimeoutSeconds(), TimeUnit.SECONDS)
                || process.exitValue() != 0 || Files.size(output) > 8192) {
                throw unavailable();
            }
            return checked(attemptId, publishAccount, bundleSha, JSON.readTree(Files.readString(output, StandardCharsets.UTF_8)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } finally {
            if (process != null && process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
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
        return new HeronBusinessException(503, "toutiao_worker_unverified", "头条 worker 配置、浏览器执行或本次官方回执不可确认");
    }

    public record Result(String status, String url, String code, String receiptJson) {
    }
}
