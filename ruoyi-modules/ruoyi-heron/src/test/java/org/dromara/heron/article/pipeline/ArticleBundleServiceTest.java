package org.dromara.heron.article.pipeline;

import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.article.image.IllustrationSource;
import org.dromara.heron.kernel.illustration.IllustrationProvenance;
import org.dromara.heron.article.publish.ArticleSandboxPublisher;
import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.domain.HeronArticleSandboxAttempt;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ArticleBundleServiceTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Map<String, ArticleBundleService.Selection> PICKS = Map.of(
        "1", new ArticleBundleService.Selection("pexels", "12"),
        "2", new ArticleBundleService.Selection("pexels", "13"),
        "3", new ArticleBundleService.Selection("pexels", "14"),
        "4", new ArticleBundleService.Selection("pexels", "15"));
    private final ArticleImageSources sources = mock(ArticleImageSources.class);
    private final ArticleBundleService bundles = new ArticleBundleService(sources);

    @Test
    void packageContainsMarkdownManifestHtmlAndVerifiedImageFiles() throws Exception {
        for (int i = 12; i < 16; i++) when(sources.load("pexels", Integer.toString(i))).thenReturn(image(i, i, 48));
        var files = unzip(bundles.build(article(), PICKS));
        // 4 张正文配图 + article.md / article.html / assets.json。
        assertEquals(7, files.size());
        String markdown = text(files, "article.md");
        String html = text(files, "article.html");
        assertTrue(markdown.contains("images/2.png"));
        assertTrue(html.contains("<img src=\"images/2.png\""));
        assertTrue(html.contains("资料图"));
        assertTrue(html.contains("&lt;script&gt;"));
        assertFalse(html.contains("<script>"));
        assertFalse(html.contains("pexels.com/@author"), "配图下不再出现作者与来源");
        var manifest = JSON.readTree(files.get("assets.json"));
        assertEquals("1", manifest.path("cover_asset_id").asString());
        var asset = manifest.path("images").get(1);
        assertEquals("PEXELS", asset.path("license").asString());
        assertTrue(asset.path("commercial_allowed").asBoolean());
        assertEquals(2, asset.path("paragraph").asInt());
        assertEquals(64, asset.path("sha256").asString().length());
        assertFalse(java.time.Instant.parse(asset.path("retrieved_at").asString()).isAfter(java.time.Instant.now()));
    }

    @Test
    void qualityReportIsOptionalAndSurvivesTheSandboxPublisher() throws Exception {
        for (int i = 12; i < 16; i++) when(sources.load("pexels", Integer.toString(i))).thenReturn(image(i, i, 48));
        var report = JSON.createObjectNode().put("schema", "heron-article-quality/1")
            .put("source_url", "https://example.test/story").put("summary", "质量 86");
        report.putObject("scores").put("combined", 86).put("grade", "A");
        var article = article();
        byte[] zip = bundles.build(article, PICKS, report);
        var files = unzip(zip);
        // 4 张正文配图 + 三个产物 + quality-report.json。
        assertEquals(8, files.size());
        var exportedReport = JSON.readTree(files.get("quality-report.json"));
        assertEquals("质量 86", exportedReport.path("summary").asString());
        assertEquals("https://example.test/story", exportedReport.path("source_url").asString());
        String html = text(files, "article.html");
        assertTrue(html.contains("热点图文 · 发布前预览"));
        assertTrue(html.contains("AI 辅助生成"));
        assertTrue(html.contains("质量 A · 86"));
        assertFalse(html.contains("pexels.com/@author"), "配图下不再出现作者与来源");
        assertTrue(html.contains("</article></main>"));
        assertFalse(html.contains("原文来源："));
        assertFalse(html.contains("本文由 AI 辅助生成"));
        assertFalse(html.contains("本页仅供发布前审阅"));
        var attempt = new HeronArticleSandboxAttempt();
        attempt.setId(7L);
        attempt.setVersionId(2L);
        attempt.setAccount("sandbox-one");
        attempt.setBundleSha256(DigestUtil.sha256Hex(zip));
        attempt.setContentSha256(DigestUtil.sha256Hex(article.toString()));
        assertTrue(new ArticleSandboxPublisher().run(attempt, zip).aiGenerated());
    }

    @Test
    void generatedArchiveIsStableAndAcceptedByTheLocalPublisher() throws Exception {
        for (int i = 12; i < 16; i++) when(sources.load("pexels", Integer.toString(i))).thenReturn(image(i, i, 48));
        var article = article();
        byte[] zip = bundles.build(article, PICKS);
        var first = unzip(zip);
        // retrieved_at 是实际组包下载时间，允许两次不同；其余文件与素材档案必须逐字节稳定。
        var again = unzip(bundles.build(article, PICKS));
        assertEquals(first.keySet(), again.keySet());
        for (String name : first.keySet()) {
            if ("assets.json".equals(name)) {
                assertEquals(withoutRetrievedAt(first.get(name)), withoutRetrievedAt(again.get(name)));
            } else {
                assertArrayEquals(first.get(name), again.get(name), name);
            }
        }
        var attempt = new HeronArticleSandboxAttempt();
        attempt.setId(7L);
        attempt.setVersionId(2L);
        attempt.setAccount("sandbox-one");
        attempt.setBundleSha256(DigestUtil.sha256Hex(zip));
        attempt.setContentSha256(DigestUtil.sha256Hex(article.toString()));
        assertFalse(new ArticleSandboxPublisher().run(attempt, zip).platformPublished());
    }

    @Test
    void rejectsMissingMappingsBeforeDownloadingAnything() {
        assertThrows(HeronBusinessException.class, () -> bundles.build(article(), Map.of()));
        verifyNoInteractions(sources);
    }

    @Test
    void rejectsTheSamePictureAtDifferentSizes() throws Exception {
        when(sources.load("pexels", "12")).thenReturn(image(12, 1, 48));
        when(sources.load("pexels", "13")).thenReturn(image(13, 1, 96));
        var error = assertThrows(HeronBusinessException.class, () -> bundles.build(article(), PICKS));
        assertEquals("article_image_duplicate", error.getCode());
        verify(sources, never()).load("pexels", "15");
    }

    @Test
    void previewBoldsOnlyTheFirstSentenceOfTextParagraphs() {
        String html = "<p>第一句是结论。第二句展开说明，读者在手机上一眼就能看到这段要讲什么，不用从头读到尾才知道重点在哪里，这才是头条正文该有的扫读节奏。</p>"
            + "<p><img src=\"images/1.jpg\" alt=\"\" /></p>"
            + "<p>资料图：一张示意图 · <a href=\"https://example.test\">来源</a></p>"
            + "<p>短句。</p>";
        String out = ArticleBundleService.emphasizeLeads(html);
        assertTrue(out.contains("<p><strong class=\"lead\">第一句是结论。</strong>第二句展开说明"));
        assertFalse(out.contains("<strong class=\"lead\"><img"));
        assertFalse(out.contains("<strong class=\"lead\">资料图"));
        assertFalse(out.contains("<strong class=\"lead\">短句。"));
        String imageOnly = "<p><img src=\"images/1.jpg\" alt=\"\" /></p>";
        assertEquals(imageOnly, ArticleBundleService.emphasizeLeads(imageOnly));
    }

    @Test
    void bundleRetriesOneTransientImageDownloadButNotLicenseRejections() throws Exception {
        when(sources.load("pexels", "12"))
            .thenThrow(new HeronBusinessException(502, "article_image_upstream", "图源连接失败"))
            .thenReturn(image(12, 12, 48));
        when(sources.load("pexels", "13")).thenReturn(image(13, 13, 48));
        when(sources.load("pexels", "14")).thenReturn(image(14, 14, 48));
        when(sources.load("pexels", "15")).thenReturn(image(15, 15, 48));
        assertEquals(7, unzip(bundles.build(article(), PICKS)).size());
        verify(sources, times(2)).load("pexels", "12");

        when(sources.load("pexels", "12")).thenThrow(new HeronBusinessException(409, "article_image_license", "图片版权闸"));
        var rejected = assertThrows(HeronBusinessException.class, () -> bundles.build(article(), PICKS));
        assertEquals("article_image_license", rejected.getCode());
        verify(sources, times(3)).load("pexels", "12");
    }

    @Test
    void generatedIllustrationWritesAiProvenanceAndGeneratedRights() throws Exception {
        var illustration = mock(IllustrationSource.class);
        var bundlesWithIllustration = new ArticleBundleService(sources, illustration);
        var provenance = new IllustrationProvenance("cloudflare-workers-ai@flux-1-schnell", "cloudflare-workers-ai",
            "plain-sketch", "1", "draw a sync flow with no text", 42L, "2026-12-15T08:30:00Z");
        byte[] png = generatedPng();
        when(illustration.load("gen-1")).thenReturn(new ArticleImageSources.VerifiedImage("illustration", "gen-1",
            "同步结构", "AI", null, URI.create("urn:heron:illustration:gen-1"),
            URI.create("urn:heron:illustration:gen-1"), "GENERATED",
            URI.create("urn:heron:illustration:license:generated"),
            URI.create("urn:heron:illustration:gen-1"), "AI 生成", "image/png", png, provenance));
        for (int i = 13; i < 16; i++) {
            when(sources.load("pexels", Integer.toString(i))).thenReturn(image(i, i, 48));
        }
        var picks = new HashMap<String, ArticleBundleService.Selection>();
        picks.put("1", new ArticleBundleService.Selection("illustration", "gen-1"));
        picks.put("2", new ArticleBundleService.Selection("pexels", "13"));
        picks.put("3", new ArticleBundleService.Selection("pexels", "14"));
        picks.put("4", new ArticleBundleService.Selection("pexels", "15"));
        var article = article();

        byte[] zip = bundlesWithIllustration.build(article, picks);
        var files = unzip(zip);
        var manifest = JSON.readTree(files.get("assets.json"));
        var asset = manifest.path("images").get(0);
        assertEquals("1", asset.path("id").asString());
        assertEquals("images/1.png", asset.path("file").asString());
        assertEquals("illustration", asset.path("provider").asString());
        assertEquals("gen-1", asset.path("provider_id").asString());
        assertEquals("GENERATED", asset.path("license").asString());
        assertEquals("GENERATED", asset.path("rights_status").asString());
        assertTrue(asset.path("ai_generated").asBoolean());
        assertTrue(asset.path("commercial_allowed").asBoolean());
        assertEquals("image/png", asset.path("media_type").asString());
        assertEquals(160, asset.path("width").asInt());
        assertEquals(90, asset.path("height").asInt());
        var generated = asset.path("generated");
        assertEquals("cloudflare-workers-ai@flux-1-schnell", generated.path("model_id").asString());
        assertEquals("cloudflare-workers-ai", generated.path("vendor").asString());
        assertEquals("plain-sketch", generated.path("style_card").asString());
        assertEquals("1", generated.path("style_card_version").asString());
        assertEquals("draw a sync flow with no text", generated.path("prompt").asString());
        assertEquals(42L, generated.path("seed").asLong());
        assertEquals("2026-12-15T08:30:00Z", generated.path("generated_at").asString());

        var attempt = new HeronArticleSandboxAttempt();
        attempt.setId(7L);
        attempt.setVersionId(2L);
        attempt.setAccount("sandbox-one");
        attempt.setBundleSha256(DigestUtil.sha256Hex(zip));
        attempt.setContentSha256(DigestUtil.sha256Hex(article.toString()));
        assertTrue(new ArticleSandboxPublisher().run(attempt, zip).aiGenerated());
    }

    private static byte[] generatedPng() throws Exception {
        var image = new BufferedImage(160, 90, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        try {
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, 160, 90);
            g.setColor(java.awt.Color.BLACK);
            g.fillRect(30, 20, 100, 50);
        } finally {
            g.dispose();
        }
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static ObjectNode article() {
        var draft = JSON.createObjectNode().put("title", "热点图解").put("cover_asset_id", "1");
        var paragraphs = draft.putArray("paragraphs");
        // 正文固定 4 段、4 张不同配图：发布契约要求 4-8 张，段长合计 2200-3000 字。
        for (int i = 1; i <= 4; i++) paragraphs.addObject()
            .put("text", "文".repeat(600) + (i == 1 ? "<script>alert(1)</script>" : ""))
            .putObject("image").put("asset_id", Integer.toString(i)).put("caption", "图注");
        return draft;
    }

    private static ArticleImageSources.VerifiedImage image(int id, int seed, int size) throws Exception {
        var random = new Random(seed);
        int[][] gray = new int[8][9];
        for (var row : gray) for (int i = 0; i < row.length; i++) row[i] = random.nextInt(256);
        var image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
            int shade = gray[y * 8 / size][x * 9 / size];
            image.setRGB(x, y, shade * 0x010101);
        }
        try (var out = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", out);
            var page = URI.create("https://www.pexels.com/photo/solar-" + id + "/");
            return new ArticleImageSources.VerifiedImage("pexels", Integer.toString(id), "Solar", "Author",
                URI.create("https://www.pexels.com/@author"), page, URI.create("https://images.pexels.com/photos/" + id + "/solar.png"),
                "PEXELS", URI.create("https://www.pexels.com/license/"), page, "Author", "image/png", out.toByteArray());
        }
    }

    private static String withoutRetrievedAt(byte[] manifest) {
        var node = JSON.readTree(manifest);
        for (var image : node.path("images")) {
            if (image instanceof ObjectNode object) object.remove("retrieved_at");
        }
        return node.toString();
    }

    private static Map<String, byte[]> unzip(byte[] zip) throws Exception {
        var entries = new HashMap<String, byte[]>();
        try (var in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (var entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) entries.put(entry.getName(), in.readAllBytes());
        }
        return entries;
    }

    private static String text(Map<String, byte[]> files, String name) {
        return new String(files.get(name), StandardCharsets.UTF_8);
    }
}
