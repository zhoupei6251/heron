package org.dromara.heron.service.impl.article;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.service.contract.ToutiaoArticleContract;
import org.dromara.heron.service.impl.shared.media.MediaAssetStorage;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 将成稿和已核验配图组装成可离线预览的文章包，不登记成可发布作品。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleBundleService {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Parser MARKDOWN = Parser.builder().build();
    private static final HtmlRenderer HTML = HtmlRenderer.builder().escapeHtml(true).sanitizeUrls(true).build();
    private final ArticleImageSources sources;

    /** 检查成稿与选图映射，返回 article.md、assets.json、article.html 和图片文件。 */
    public byte[] build(JsonNode article, Map<String, Selection> picks) {
        var errors = ToutiaoArticleContract.violations(article);
        if (!errors.isEmpty()) throw conflict("article_contract_invalid", "成稿结构闸：" + String.join("；", errors.stream().limit(8).toList()));
        var slots = slots(article);
        if (picks == null || !slots.keySet().equals(picks.keySet()) || picks.values().stream().anyMatch(java.util.Objects::isNull)) {
            throw conflict("article_image_selection", "图文组装闸：每个封面或正文图片位置都必须对应一个图源 ID，不能缺漏或多传");
        }
        if (new HashSet<>(picks.values()).size() != picks.size()) {
            throw conflict("article_image_duplicate", "图文去重闸：相同图源图片不能用于两个不同位置");
        }
        var images = new LinkedHashMap<String, Asset>();
        for (String id : slots.keySet()) {
            Selection pick = picks.get(id);
            try {
                var image = sources.load(pick.provider(), pick.id());
                var info = MediaAssetStorage.inspectImage(image.bytes());
                if (!info.mediaType().equals(image.mediaType())) {
                    throw conflict("article_image_invalid", "图片声明 MIME 与实际内容不一致");
                }
                String hash = DigestUtil.sha256Hex(image.bytes());
                if (images.values().stream().anyMatch(a -> a.sha256().equals(hash)
                    || Long.bitCount(a.info().differenceHash() ^ info.differenceHash()) <= 5)) {
                    throw conflict("article_image_duplicate", "图文去重闸：同一张或近似图片已用于其他位置");
                }
                String file = "images/" + id + ("PNG".equals(info.format()) ? ".png" : ".jpg");
                images.put(id, new Asset(image, info, file, hash));
            } catch (HeronBusinessException e) {
                log.warn("图文配图失败 slot={} provider={} code={}", id, pick.provider(), e.getCode());
                throw new HeronBusinessException(e.getStatus(), e.getCode(), "图片位置 " + id + "：" + e.getMessage(), e);
            }
        }
        String markdown = markdown(article, images);
        String title = org.springframework.web.util.HtmlUtils.htmlEscape(article.path("title").asString());
        String html = "<!doctype html>\n<html lang=\"zh-CN\"><head><meta charset=\"UTF-8\"><title>" + title
            + "</title></head><body><article>\n" + HTML.render(MARKDOWN.parse(markdown)) + "</article></body></html>\n";
        return archive(markdown, manifest(article, images, slots), html, images);
    }

    private static Map<String, Integer> slots(JsonNode article) {
        var results = new LinkedHashMap<String, Integer>();
        var paragraphs = article.path("paragraphs");
        for (int i = 0; i < paragraphs.size(); i++) {
            JsonNode id = paragraphs.get(i).path("image").path("asset_id");
            if (id.isString()) results.put(id.asString(), i + 1);
        }
        results.putIfAbsent(article.path("cover_asset_id").asString(), 0);
        return results;
    }

    private static String markdown(JsonNode article, Map<String, Asset> images) {
        StringBuilder out = new StringBuilder("# ").append(markdownText(article.path("title").asString())).append("\n\n");
        for (JsonNode paragraph : article.path("paragraphs")) {
            out.append(markdownText(paragraph.path("text").asString())).append("\n\n");
            JsonNode image = paragraph.path("image");
            if (!image.isObject()) continue;
            Asset asset = images.get(image.path("asset_id").asString());
            var source = asset.source();
            String caption = "资料图：" + markdownText(image.path("caption").asString());
            out.append("![").append(caption).append("](").append(asset.file()).append(")\n\n")
                .append(caption).append(" · ");
            if (!source.credit().isBlank()) {
                out.append(source.creatorUrl() == null ? markdownText(source.credit()) : link(source.credit(), source.creatorUrl())).append(" · ");
            }
            if ("openverse".equals(source.provider()) && !source.title().isBlank()) {
                out.append(markdownText(source.title())).append(" · ");
            }
            out.append(link("来源" + ("pexels".equals(source.provider()) ? " Pexels" : " Wikimedia Commons"), source.sourcePage()))
                .append(" · ").append(link(source.license(), source.licenseUrl())).append("\n\n");
        }
        return out.toString();
    }

    private static String link(String label, URI uri) {
        return "[" + markdownText(label) + "](<" + uri.toASCIIString() + ">)";
    }

    /** 稿件字段是纯文本，不让外部提供 Markdown 指令或 HTML。 */
    private static String markdownText(String text) {
        return text.strip().replaceAll("\\R+", " ").replaceAll("([\\p{Punct}])", "\\\\$1");
    }

    private static ObjectNode manifest(JsonNode article, Map<String, Asset> images, Map<String, Integer> slots) {
        String cover = article.path("cover_asset_id").asString();
        var manifest = JSON.createObjectNode().put("schema", "heron-article-assets/1")
            .put("content_sha256", DigestUtil.sha256Hex(article.toString())).put("cover_asset_id", cover);
        var list = manifest.putArray("images");
        images.forEach((id, asset) -> {
            var source = asset.source();
            var info = asset.info();
            int position = slots.get(id);
            var node = list.addObject().put("id", id).put("file", asset.file()).put("cover", id.equals(cover))
                .put("provider", source.provider()).put("provider_id", source.id()).put("title", source.title())
                .put("source_url", source.imageUrl().toASCIIString()).put("source_page_url", source.sourcePage().toASCIIString())
                .put("creator", source.creator()).put("license", source.license()).put("license_url", source.licenseUrl().toASCIIString())
                .put("attribution_text", source.credit()).put("permission_evidence", source.evidence().toASCIIString())
                .put("sha256", asset.sha256()).put("dhash", "%016x".formatted(info.differenceHash()))
                .put("width", info.width()).put("height", info.height()).put("media_type", info.mediaType()).put("usage", "illustration");
            if (source.creatorUrl() != null) node.put("creator_url", source.creatorUrl().toASCIIString());
            if (position > 0) node.put("paragraph", position)
                .put("caption", "资料图：" + article.path("paragraphs").get(position - 1).path("image").path("caption").asString());
        });
        return manifest;
    }

    private static byte[] archive(String markdown, ObjectNode manifest, String html, Map<String, Asset> images) {
        var buffer = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(buffer, StandardCharsets.UTF_8)) {
            write(zip, "article.md", markdown.getBytes(StandardCharsets.UTF_8));
            write(zip, "assets.json", JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(manifest));
            write(zip, "article.html", html.getBytes(StandardCharsets.UTF_8));
            for (var image : images.values()) write(zip, image.file(), image.source().bytes());
        } catch (IOException e) {
            throw new HeronBusinessException(500, "article_bundle_failed", "图文组装闸：无法打包文章", e);
        }
        return buffer.toByteArray();
    }

    private static void write(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        var entry = new ZipEntry(name);
        // 不把打包时刻写入 ZIP：相同内容和素材应得到相同包指纹。
        entry.setTimeLocal(java.time.LocalDateTime.of(1980, 1, 1, 0, 0));
        zip.putNextEntry(entry);
        zip.write(bytes);
        zip.closeEntry();
    }

    private static HeronBusinessException conflict(String code, String message) {
        return new HeronBusinessException(409, code, message);
    }

    /** 用图源和图源 ID 选图，不接收 URL 或客户端自报的许可证。 */
    public record Selection(String provider, String id) { }

    private record Asset(ArticleImageSources.VerifiedImage source, MediaAssetStorage.ImageInfo info, String file, String sha256) { }
}
