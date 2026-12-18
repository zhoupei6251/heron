package org.dromara.heron.article.publish;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronArticleSandboxAttempt;
import org.dromara.heron.domain.HeronBusinessException;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipInputStream;

/** 本地发布模拟器：验证提交包与预览字段，不打开浏览器、不请求平台。 */
@Slf4j
@Component
public class ArticleSandboxPublisher {
    public static final int MAX_BUNDLE_BYTES = 8 * 1024 * 1024;
    private static final int MAX_ENTRY_BYTES = 3 * 1024 * 1024;
    private static final Set<String> TEXT_FILES = Set.of("article.md", "article.html", "assets.json", "quality-report.json");
    private static final Set<String> REQUIRED_TEXT_FILES = Set.of("article.md", "article.html", "assets.json");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 以版本和包指纹为锚，检查封面、正文插图位置及字节后产生本地回执。 */
    public Receipt run(HeronArticleSandboxAttempt attempt, byte[] archive) {
        int images = validateArchive(archive, attempt.getBundleSha256(), attempt.getContentSha256());
        log.info("图文沙箱校验通过 attemptId={} versionId={} bytes={} images={}",
            attempt.getId(), attempt.getVersionId(), archive.length, images);
        return receipt(attempt);
    }

    /** 冻结恢复、沙箱登记和提交都验证同一份 ZIP，不创建尝试或回执。 */
    public static int validateArchive(byte[] archive, String bundleSha, String contentSha) {
        return validatedImages(archive, bundleSha, contentSha).size();
    }

    /** 清单和字节来自同一次解包。只有整包、稿件、所有图片指纹及图位都校验通过后才返回。 */
    public static List<ArchiveImage> validatedImages(byte[] archive, String bundleSha, String contentSha) {
        if (archive == null || archive.length > MAX_BUNDLE_BYTES || !DigestUtil.sha256Hex(archive).equals(bundleSha)) {
            throw invalid("冻结 ZIP 与登记指纹不一致或超限");
        }
        Map<String, byte[]> files = unzip(archive);
        var manifest = manifest(files.get("assets.json"));
        String markdown = new String(files.get("article.md"), StandardCharsets.UTF_8);
        String html = new String(files.get("article.html"), StandardCharsets.UTF_8);
        if (!markdown.startsWith("# ") || !html.contains("<article>") || !html.contains("<h1>")
            || !"heron-article-assets/1".equals(manifest.path("schema").asString(""))
            || contentSha == null || !contentSha.equals(manifest.path("content_sha256").asString(""))) {
            throw invalid("标题、正文或图片清单未对应冻结稿件");
        }
        var images = manifest.path("images");
        // 与 ToutiaoArticleContract 对齐：正文 3–8 张（不含封面），封面单独占一个资产位，最多共 9 张。
        if (!images.isArray() || images.size() < 3 || images.size() > 9) throw invalid("图片清单数量不合法");
        var checked = new ArrayList<ArchiveImage>(images.size());
        String coverId = manifest.path("cover_asset_id").asString("");
        var referenced = new HashSet<>(REQUIRED_TEXT_FILES);
        referenced.addAll(files.keySet().stream().filter(TEXT_FILES::contains).toList());
        int cover = 0, lastParagraph = 0, lastImage = -1, bodyImages = 0;
        for (var image : images) {
            String id = image.path("id").asString("");
            String file = image.path("file").asString("");
            if (!file.matches("images/" + (id.matches("[1-9][0-9]{0,18}") ? id : "invalid") + "\\.(png|jpg)")
                || !referenced.add(file) || !files.containsKey(file)
                || !DigestUtil.sha256Hex(files.get(file)).equals(image.path("sha256").asString(""))) {
                throw invalid("图片清单的文件引用或图片指纹不匹配");
            }
            checked.add(new ArchiveImage(image, files.get(file)));
            boolean isCover = image.path("cover").asBoolean(false);
            if (isCover != id.equals(coverId)) throw invalid("封面标记与封面引用不一致");
            if (isCover) cover++;
            if (image.has("paragraph")) {
                int paragraph = image.path("paragraph").asInt(0);
                int location = html.indexOf("src=\"" + file + "\"");
                if (paragraph <= lastParagraph || location <= lastImage || !markdown.contains("](" + file + ")")) {
                    throw invalid("正文配图未按清单顺序编入 Markdown 和 HTML");
                }
                lastParagraph = paragraph;
                lastImage = location;
                bodyImages++;
            } else if (!isCover) throw invalid("图片没有正文位置或封面用途");
        }
        if (cover != 1 || bodyImages < 3 || bodyImages > 8 || !referenced.equals(files.keySet())) {
            throw invalid("封面、正文图数或 ZIP 文件集合与清单不符");
        }
        return List.copyOf(checked);
    }

    public record ArchiveImage(JsonNode metadata, byte[] bytes) { }

    /** 只解包校验过的文章包条目形状，为真实 worker 提供相同的文件白名单。 */
    public static Map<String, byte[]> unzip(byte[] archive) {
        var files = new HashMap<String, byte[]>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(archive), StandardCharsets.UTF_8)) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String name = entry.getName();
                // 4 个文本文件 + 最多 9 张图片 = 13 个条目。
                if (files.size() >= 14 || files.containsKey(name) || (!TEXT_FILES.contains(name) && !name.matches("images/[1-9][0-9]{0,18}\\.(png|jpg)"))) {
                    throw invalid("ZIP 含未知或重复文件");
                }
                byte[] bytes = zip.readNBytes(MAX_ENTRY_BYTES + 1);
                if (bytes.length == 0 || bytes.length > MAX_ENTRY_BYTES) throw invalid("ZIP 条目为空或超限");
                files.put(name, bytes);
            }
        } catch (IOException | IllegalArgumentException e) {
            throw invalid("ZIP 文件无法校验");
        }
        if (!files.keySet().containsAll(REQUIRED_TEXT_FILES)) throw invalid("ZIP 缺少 Markdown、HTML 或图片清单");
        return files;
    }

    private static JsonNode manifest(byte[] bytes) {
        try {
            return JSON.readTree(bytes);
        } catch (JacksonException e) {
            throw invalid("图片清单 JSON 无法读取");
        }
    }

    public static Receipt receipt(HeronArticleSandboxAttempt attempt) {
        return new Receipt(Long.toString(attempt.getId()), Long.toString(attempt.getVersionId()), "sandbox", attempt.getAccount(),
            attempt.getBundleSha256(), false, true, false);
    }

    private static HeronBusinessException invalid(String message) {
        log.debug("沙箱提交包校验失败: {}", message);
        return new HeronBusinessException(409, "article_sandbox_package_invalid", "沙箱提交包校验：" + message);
    }

    /** 没有作品 ID 或外链；声明字段只是沙箱演练值。 */
    public record Receipt(String attemptId, String versionId, String publishSource, String account, String bundleSha256,
                   boolean platformPublished, boolean aiGenerated, boolean original) { }
}
