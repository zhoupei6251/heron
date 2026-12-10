package org.dromara.heron.content.article;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.config.properties.ArticleAutoProperties;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.HeronArticleAutoRun;
import org.dromara.heron.domain.HeronBusinessException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** 将冻结稿件、图片与指纹交给独立的官方后台浏览器 worker。 */
@Slf4j
@Component
@RequiredArgsConstructor
class ToutiaoArticleWorker {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Path SCRIPT = Path.of("data/tools/toutiao/publish.mjs");
    private static final Set<String> OUTCOMES = Set.of("failed", "need_reauth", "unknown", "submitted", "published");
    private final HeronProductionProperties production;
    private final ArticleAutoProperties policy;

    /** 不启动浏览器的准入检查；实际身份和界面再次由 worker 核对。 */
    void requireAuthorizedProfile(String account) {
        var path = policy.getBrowserProfileConfig();
        try {
            if (path == null || !Files.isRegularFile(path) || Files.size(path) > 32768 || !Files.isRegularFile(SCRIPT)
                || path.toRealPath().startsWith(Path.of("").toAbsolutePath().toRealPath())) throw unavailable();
            var cfg = JSON.readTree(Files.readAllBytes(path));
            if (!cfg.path("approved").asBoolean(false) || !cfg.path("takedownVerified").asBoolean(false)
                || cfg.path("authorizationRef").asString("").isBlank() || !account.equals(cfg.path("account").asString(""))) throw unavailable();
        } catch (IOException e) {
            throw unavailable();
        }
    }

    /** 真实提交或只读核对；无有效回执即由上层保留 unknown。 */
    Result invoke(HeronArticleAutoRun run, String snapshot, boolean inspect) {
        requireAuthorizedProfile(run.getAccount());
        if (!DigestUtil.sha256Hex(snapshot).equals(run.getContentSha256())) throw unavailable();
        Path dir = null;
        Process process = null;
        try {
            dir = Files.createTempDirectory("heron-toutiao-");
            Path request = dir.resolve("request.json");
            Path output = dir.resolve("result.json");
            var article = JSON.readTree(snapshot);
            var job = JSON.createObjectNode().put("attemptId", Long.toString(run.getId())).put("account", run.getAccount())
                .put("bundleSha256", run.getBundleSha256()).put("title", article.path("title").asString())
                .put("sourceUrl", run.getEvidenceUrl()).put("mode", inspect ? "inspect" : "publish");
            if (!inspect) {
                if (!DigestUtil.sha256Hex(run.getArchive()).equals(run.getBundleSha256())) throw unavailable();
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
                    var image = ((tools.jackson.databind.node.ObjectNode) body.get(pos)).putObject("image").put("file", name)
                        .put("caption", credit);
                    var links = image.putArray("links");
                    links.addObject().put("text", (stock ? "图片来源 " : "图片原页 ") + ArticleImageSources.sourceLabel(provider))
                        .put("href", asset.path("source_page_url").asString());
                    links.addObject().put("text", asset.path("license").asString()).put("href", asset.path("license_url").asString());
                    if (asset.hasNonNull("creator_url")) links.addObject()
                        .put("text", "pixabay".equals(provider) ? "作者" : "摄影师")
                        .put("href", asset.path("creator_url").asString());
                }
            }
            Files.writeString(request, job.toString(), StandardCharsets.UTF_8);
            process = new ProcessBuilder(production.getNode(), SCRIPT.toAbsolutePath().toString(), request.toString(),
                policy.getBrowserProfileConfig().toAbsolutePath().toString()).redirectError(ProcessBuilder.Redirect.DISCARD)
                .redirectOutput(output.toFile()).start();
            if (!process.waitFor(240, TimeUnit.SECONDS) || process.exitValue() != 0 || Files.size(output) > 4096) throw unavailable();
            return checked(run, JSON.readTree(Files.readString(output, StandardCharsets.UTF_8)));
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

    static Result checked(HeronArticleAutoRun run, JsonNode response) {
        String status = response.path("status").asString("");
        String url = response.path("url").asString("");
        if (!Long.toString(run.getId()).equals(response.path("attemptId").asString(""))
            || !run.getAccount().equals(response.path("account").asString("")) || !run.getBundleSha256().equals(response.path("bundleSha256").asString(""))
            || !OUTCOMES.contains(status) || ("published".equals(status) ? !officialArticle(url) : !url.isEmpty())) throw unavailable();
        String code = response.path("code").asString("");
        if (!code.isEmpty() && !code.matches("[a-z_]{1,48}")) throw unavailable();
        return new Result(status, url.isEmpty() ? null : url, code.isEmpty() ? null : code,
            JSON.createObjectNode().put("attemptId", Long.toString(run.getId())).put("account", run.getAccount())
                .put("bundleSha256", run.getBundleSha256()).put("status", status).put("url", url).put("code", code).toString());
    }

    private static boolean officialArticle(String raw) {
        try {
            URI url = URI.create(raw);
            return "https".equals(url.getScheme()) && "www.toutiao.com".equals(url.getHost()) && url.getPort() == -1
                && url.getUserInfo() == null && url.getRawQuery() == null && url.getRawFragment() == null
                && url.getRawPath().matches("/article/[1-9][0-9]{7,24}/?");
        } catch (IllegalArgumentException e) { return false; }
    }

    private static void cleanup(Path directory) {
        try (var walk = Files.walk(directory)) {
            for (var path : walk.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        } catch (IOException e) { log.warn("图文发布本次临时目录清理失败: {}", e.getClass().getSimpleName()); }
    }

    private static HeronBusinessException unavailable() {
        return new HeronBusinessException(503, "toutiao_worker_unverified", "头条账号许可、浏览器执行或本次官方回执不可确认");
    }

    record Result(String status, String url, String code, String receiptJson) { }
}
