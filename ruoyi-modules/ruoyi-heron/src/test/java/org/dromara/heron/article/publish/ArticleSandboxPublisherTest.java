package org.dromara.heron.article.publish;

import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.domain.HeronArticleSandboxAttempt;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

public class ArticleSandboxPublisherTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ArticleSandboxPublisher publisher = new ArticleSandboxPublisher();

    @Test
    void validatesLocalDraftAndReturnsOnlyASandboxReceipt() throws Exception {
        byte[] zip = fixture(true, true);
        var receipt = publisher.run(attempt(zip), zip);
        assertEquals("sandbox", receipt.publishSource());
        assertFalse(receipt.platformPublished());
        assertTrue(receipt.aiGenerated());
        assertFalse(receipt.original());
    }

    @Test
    void refusesMissingBodyPlacementEvenWithValidBundleFingerprint() throws Exception {
        byte[] zip = fixture(false, true);
        assertThrows(HeronBusinessException.class, () -> publisher.run(attempt(zip), zip));
    }

    @Test
    void refusesChangedImageBytesEvenWithValidBundleFingerprint() throws Exception {
        byte[] zip = fixture(true, false);
        assertThrows(HeronBusinessException.class, () -> publisher.run(attempt(zip), zip));
    }

    private static HeronArticleSandboxAttempt attempt(byte[] zip) {
        var attempt = new HeronArticleSandboxAttempt();
        attempt.setId(7L);
        attempt.setVersionId(2L);
        attempt.setAccount("sandbox-one");
        attempt.setContentSha256("a".repeat(64));
        attempt.setBundleSha256(DigestUtil.sha256Hex(zip));
        return attempt;
    }

    private static byte[] fixture(boolean placement, boolean originalImage) throws Exception {
        return fixture(placement, originalImage, "a".repeat(64));
    }

    public static byte[] fixture(boolean placement, boolean originalImage, String contentSha) throws Exception {
        var parts = new LinkedHashMap<String, String>();
        var manifest = JSON.createObjectNode().put("schema", "heron-article-assets/1")
            .put("cover_asset_id", "1").put("content_sha256", contentSha);
        var images = manifest.putArray("images");
        StringBuilder md = new StringBuilder("# 文章\n\n"), html = new StringBuilder("<article><h1>文章</h1>\n");
        for (int i = 1; i <= 3; i++) {
            String file = "images/" + i + ".png";
            String text = "image-" + i;
            images.addObject().put("id", "" + i).put("file", file).put("cover", i == 1).put("paragraph", i)
                .put("sha256", DigestUtil.sha256Hex(text));
            parts.put(file, originalImage ? text : text + "changed");
            md.append("![配图](").append(file).append(")\n\n");
            if (placement || i != 2) html.append("<img src=\"").append(file).append("\" />\n");
        }
        parts.put("article.md", md.toString());
        parts.put("article.html", html.append("</article>").toString());
        parts.put("assets.json", manifest.toString());
        parts.put("quality-report.json", "{\"summary\":\"离线固定用例\"}");
        var buffer = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(buffer)) {
            for (Map.Entry<String, String> part : parts.entrySet()) {
                zip.putNextEntry(new ZipEntry(part.getKey()));
                zip.write(part.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return buffer.toByteArray();
    }
}
