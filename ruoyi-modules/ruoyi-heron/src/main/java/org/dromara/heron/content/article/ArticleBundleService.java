package org.dromara.heron.content.article;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.api.contract.ToutiaoArticleContract;
import org.dromara.heron.studio.media.MediaAssetStorage;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
    private static final String CSS = """
        :root{--ink:#1d1b19;--muted:#81776b;--line:#e8dfd2;--accent:#b83b24;--paper:#fffdf8;--bg:#f2ede4}
        *{box-sizing:border-box}
        html{background:var(--bg)}
        body{margin:0;color:var(--ink);background:var(--bg);font-family:-apple-system,BlinkMacSystemFont,"PingFang SC","Microsoft YaHei",sans-serif;-webkit-font-smoothing:antialiased}
        .page{max-width:680px;margin:0 auto;padding:30px 24px 56px;background:var(--paper);min-height:100vh}
        .masthead{padding:6px 0 22px;border-bottom:1px solid var(--line)}
        .kicker{font-size:12px;letter-spacing:.18em;color:var(--accent);font-weight:700}
        h1{font-size:29px;line-height:1.37;margin:12px 0 16px;letter-spacing:-.4px}
        .meta{display:flex;flex-wrap:wrap;gap:8px;align-items:center;font-size:12px;color:var(--muted)}
        .meta span{padding:4px 9px;border:1px solid var(--line);border-radius:999px;background:#faf6ee}
        .meta .badge{border-color:#e3b6a8;color:var(--accent);background:#fff3ee;font-weight:700}
        .cover{margin:24px 0 8px}
        figure{margin:26px 0}
        img{display:block;width:100%;height:auto;border-radius:12px;background:#eee7da}
        figcaption{font-size:12px;color:var(--muted);margin-top:8px;line-height:1.6}
        article{padding-top:14px}
        article h1{display:none}
        article p{font-size:17px;line-height:1.92;margin:0 0 20px;letter-spacing:.01em}
        article p:first-of-type{font-size:18px;line-height:1.8;color:#2a2622}
        article strong{color:#111;background:linear-gradient(transparent 62%,#ffe0b8 62%);padding:0 2px}
        article p strong.lead{background:none;color:#111;font-weight:700;padding:0;letter-spacing:.01em}
        article a{color:var(--accent)}
        .source{margin-top:34px;padding-top:18px;border-top:1px solid var(--line);font-size:12px;line-height:1.8;color:var(--muted);word-break:break-all}
        .source p{margin:0 0 6px}
        .source a{color:var(--accent);text-decoration:none}
        .source .fine{color:#a79b8d}
        @media (max-width:520px){.page{padding:22px 18px 42px}h1{font-size:25px}article p{font-size:16.5px}}
        """;
    private static final int IMAGE_EDGE = 1600;
    private static final int IMAGE_BYTES = 900_000;
    private final ArticleImageSources sources;

    /** 检查成稿与选图映射，返回 article.md、assets.json、article.html 和图片文件。 */
    public byte[] build(JsonNode article, Map<String, Selection> picks) {
        return build(article, picks, null);
    }

    /** 自动线额外带入质量报告；人工稿没有报告时保持原三件套不变。 */
    public byte[] build(JsonNode article, Map<String, Selection> picks, JsonNode qualityReport) {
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
                var prepared = prepare(loadWithRetry(pick));
                var image = prepared.image();
                var info = prepared.info();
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
        String markdown = ArticleMarkdown.render(article, references(images));
        String bodyMarkdown = markdown;
        int firstBreak = markdown.indexOf("\n\n");
        if (bodyMarkdown.startsWith("# ") && firstBreak > 0) bodyMarkdown = markdown.substring(firstBreak + 2);
        String html = preview(article, emphasizeLeads(HTML.render(MARKDOWN.parse(bodyMarkdown))), images, qualityReport);
        return archive(markdown, manifest(article, images, slots), html, images, qualityReport);
    }

    /** 组包阶段会再次下载选中的图；图源瞬时断连（如 Wikimedia NoHttpResponseException）只重试一次，版权/格式类拒绝不重试。 */
    private ArticleImageSources.VerifiedImage loadWithRetry(Selection pick) {
        try {
            return sources.load(pick.provider(), pick.id());
        } catch (HeronBusinessException e) {
            if (!"article_image_upstream".equals(e.getCode())) throw e;
            log.warn("图文配图下载瞬时失败，1.5 秒后重试一次 provider={} id={} reason={}", pick.provider(), pick.id(), e.getMessage());
            try {
                Thread.sleep(1500);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw e;
            }
            return sources.load(pick.provider(), pick.id());
        }
    }

    private static final Pattern TEXT_PARAGRAPH = Pattern.compile("<p>([^<]+)</p>");
    private static final int LEAD_SCAN = 90;

    /**
     * 头条正文习惯把每段第一句加粗，手机上一眼能扫到结论。只处理纯文字正文段；
     * 带链接的图注与来源行不匹配，图注段落再按“资料图”前缀排除。Markdown 仍是单一源，这里只影响预览页。
     */
    static String emphasizeLeads(String bodyHtml) {
        Matcher matcher = TEXT_PARAGRAPH.matcher(bodyHtml);
        if (!matcher.find()) return bodyHtml;
        StringBuilder out = new StringBuilder(bodyHtml.length() + 128);
        matcher.reset();
        while (matcher.find()) {
            String text = matcher.group(1);
            String replacement = matcher.group();
            if (!text.startsWith("资料图") && text.length() >= 40) {
                int end = -1;
                for (int i = 0; i < text.length() && i < LEAD_SCAN; i++) {
                    if ("。！？".indexOf(text.charAt(i)) >= 0) {
                        end = i + 1;
                        break;
                    }
                }
                if (end > 0) {
                    replacement = "<p><strong class=\"lead\">" + text.substring(0, end) + "</strong>" + text.substring(end) + "</p>";
                }
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /** 大图先压到手机可用的边长和体积，避免 30MB 原图把发布包撑爆。 */
    private static PreparedImage prepare(ArticleImageSources.VerifiedImage source) {
        var info = MediaAssetStorage.inspectImage(source.bytes());
        if (source.bytes().length <= IMAGE_BYTES && Math.max(info.width(), info.height()) <= IMAGE_EDGE) {
            return new PreparedImage(source, info);
        }
        try {
            BufferedImage original = ImageIO.read(new ByteArrayInputStream(source.bytes()));
            if (original == null) return new PreparedImage(source, info);
            byte[] bytes = null;
            for (int edge : new int[] {IMAGE_EDGE, 1200, 960}) {
                bytes = jpeg(scale(original, edge));
                if (bytes.length <= IMAGE_BYTES) break;
            }
            var image = new ArticleImageSources.VerifiedImage(source.provider(), source.id(), source.title(),
                source.creator(), source.creatorUrl(), source.sourcePage(), source.imageUrl(), source.license(),
                source.licenseUrl(), source.evidence(), source.credit(), "image/jpeg", bytes);
            return new PreparedImage(image, MediaAssetStorage.inspectImage(bytes));
        } catch (IOException e) {
            throw conflict("article_image_invalid", "图文组装闸：图片压缩失败");
        }
    }

    private static BufferedImage scale(BufferedImage original, int edge) {
        double ratio = Math.min(1.0, (double) edge / Math.max(original.getWidth(), original.getHeight()));
        int width = Math.max(1, (int) Math.round(original.getWidth() * ratio));
        int height = Math.max(1, (int) Math.round(original.getHeight() * ratio));
        var scaled = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = scaled.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            graphics.drawImage(original, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return scaled;
    }

    private static byte[] jpeg(BufferedImage image) throws IOException {
        var out = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "jpg", out)) throw new IOException("no jpeg writer");
        return out.toByteArray();
    }

    /** 手机竖屏预览：标题、封面、正文、图注、来源和 AI 声明都在同一页，便于发布前人工判断。 */
    private static String preview(JsonNode article, String bodyHtml,
                                  Map<String, Asset> images, JsonNode qualityReport) {
        String title = org.springframework.web.util.HtmlUtils.htmlEscape(article.path("title").asString());
        String coverId = article.path("cover_asset_id").asString("");
        Asset cover = images.get(coverId);
        String sourceUrl = qualityReport == null ? "" : qualityReport.path("source_url").asString("");
        String grade = qualityReport == null ? "" : qualityReport.path("scores").path("grade").asString("");
        int score = qualityReport == null ? 0 : qualityReport.path("scores").path("combined").asInt(0);
        var html = new StringBuilder(8192);
        html.append("<!doctype html>\n<html lang=\"zh-CN\"><head><meta charset=\"UTF-8\">")
            .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
            .append("<title>").append(title).append("</title><style>").append(CSS).append("</style></head><body><main class=\"page\">")
            .append("<header class=\"masthead\"><div class=\"kicker\">热点图文 · 发布前预览</div><h1>")
            .append(title).append("</h1><div class=\"meta\"><span>AI 辅助生成</span><span>资料图</span><span>事实链见质量报告</span>");
        if (!grade.isEmpty()) html.append("<span class=\"badge\">质量 ").append(grade).append(" · ").append(score).append("</span>");
        html.append("</div></header>");
        // 封面和正文首图经常是同一张图；预览页再放一次会形成明显的重复，封面只保留一次。
        boolean coverRepeated = coverId.equals(firstBodyImageId(article));
        if (cover != null && !coverRepeated) {
            html.append("<figure class=\"cover\"><img src=\"").append(cover.file()).append("\" alt=\"\">")
                .append("<figcaption>资料图</figcaption></figure>");
        }
        html.append("<article>").append(bodyHtml).append("</article>")
            .append("<footer class=\"source\">");
        if (!sourceUrl.isBlank()) {
            html.append("<p>原文来源：<a href=\"").append(org.springframework.web.util.HtmlUtils.htmlEscape(sourceUrl))
                .append("\" rel=\"noreferrer\">").append(org.springframework.web.util.HtmlUtils.htmlEscape(sourceUrl))
                .append("</a></p>");
        }
        html.append("<p>本文由 AI 辅助生成，图片为可商用资料图，文中事实以原文为准。</p>")
            .append("<p class=\"fine\">本页仅供发布前审阅，不代表平台已发布。</p></footer></main></body></html>\n");
        return html.toString();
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

    private static String firstBodyImageId(JsonNode article) {
        for (JsonNode paragraph : article.path("paragraphs")) {
            JsonNode id = paragraph.path("image").path("asset_id");
            if (id.isString() && !id.asString().isBlank()) return id.asString();
        }
        return "";
    }

    /** 导出所需的配图展示要素；正文渲染统一走 ArticleMarkdown，保证导出与导入同源。 */
    private static Map<String, ArticleMarkdown.AssetRef> references(Map<String, Asset> images) {
        var references = new LinkedHashMap<String, ArticleMarkdown.AssetRef>();
        images.forEach((id, asset) -> {
            var source = asset.source();
            references.put(id, new ArticleMarkdown.AssetRef(asset.file(), source.provider(), source.title(),
                source.credit(), source.creatorUrl() == null ? null : source.creatorUrl().toASCIIString(),
                source.sourcePage().toASCIIString(), source.license(), source.licenseUrl().toASCIIString()));
        });
        return references;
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

    private static byte[] archive(String markdown, ObjectNode manifest, String html,
                                  Map<String, Asset> images, JsonNode qualityReport) {
        var buffer = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(buffer, StandardCharsets.UTF_8)) {
            write(zip, "article.md", markdown.getBytes(StandardCharsets.UTF_8));
            write(zip, "assets.json", JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(manifest));
            write(zip, "article.html", html.getBytes(StandardCharsets.UTF_8));
            if (qualityReport != null) {
                write(zip, "quality-report.json", JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(qualityReport));
            }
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

    private record PreparedImage(ArticleImageSources.VerifiedImage image, MediaAssetStorage.ImageInfo info) { }
}
