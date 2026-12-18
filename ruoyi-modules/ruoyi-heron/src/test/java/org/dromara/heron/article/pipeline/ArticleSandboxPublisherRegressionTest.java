package org.dromara.heron.article.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import cn.hutool.crypto.digest.DigestUtil;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.dromara.heron.article.publish.ArticleSandboxPublisher;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * 沙箱包校验与成稿契约对齐：允许 8 张正文图 + 1 张封面（共 9 张资产），不再把合法长图文误拒。
 */
@DisplayName("图文沙箱包校验：正文 3–8 张图与封面")
class ArticleSandboxPublisherRegressionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static byte[] archive(int bodyImages) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            Map<String, byte[]> files = new LinkedHashMap<>();
            StringBuilder markdown = new StringBuilder("# 标题\n\n");
            StringBuilder html = new StringBuilder("<article><h1>标题</h1>");
            String contentSha = DigestUtil.sha256Hex("article-content");
            String coverId = String.valueOf(bodyImages + 1);
            String coverFile = "images/" + coverId + ".png";
            StringBuilder manifestImages = new StringBuilder();
            for (int i = 1; i <= bodyImages; i++) {
                String name = "images/" + i + ".png";
                byte[] image = ("png-" + i).getBytes(StandardCharsets.UTF_8);
                files.put(name, image);
                markdown.append("![图").append(i).append("](").append(name).append(")\n\n");
                html.append("<img src=\"").append(name).append("\">");
                manifestImages.append(manifestImages.isEmpty() ? "" : ",")
                    .append("{\"id\":\"").append(i).append("\",\"file\":\"").append(name)
                    .append("\",\"sha256\":\"").append(DigestUtil.sha256Hex(image))
                    .append("\",\"paragraph\":").append(i).append(",\"cover\":false}");
            }
            files.put("article.md", markdown.toString().getBytes(StandardCharsets.UTF_8));
            files.put("article.html", html.append("</article>").toString().getBytes(StandardCharsets.UTF_8));
            String manifest = "{\"schema\":\"heron-article-assets/1\",\"content_sha256\":\"" + contentSha
                + "\",\"cover_asset_id\":\"" + coverId + "\",\"images\":[" + manifestImages
                + ",{\"id\":\"" + coverId + "\",\"file\":\"" + coverFile + "\",\"sha256\":\""
                + DigestUtil.sha256Hex("cover".getBytes(StandardCharsets.UTF_8))
                + "\",\"cover\":true}]}";
            files.put("assets.json", manifest.getBytes(StandardCharsets.UTF_8));
            files.put(coverFile, "cover".getBytes(StandardCharsets.UTF_8));
            for (var entry : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    @Test
    @DisplayName("8 张正文图 + 封面可被沙箱校验接受，与 ToutiaoArticleContract 上限一致")
    void eightBodyImagesPlusCoverAreAccepted() throws Exception {
        byte[] zip = archive(8);
        String contentSha = DigestUtil.sha256Hex("article-content");
        assertEquals(9, ArticleSandboxPublisher.validateArchive(zip, DigestUtil.sha256Hex(zip), contentSha));
    }

    @Test
    @DisplayName("超过 8 张正文图仍被拒绝")
    void nineBodyImagesAreRejected() throws Exception {
        byte[] zip = archive(9);
        String contentSha = DigestUtil.sha256Hex("article-content");
        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> ArticleSandboxPublisher.validateArchive(zip, DigestUtil.sha256Hex(zip), contentSha));
        assertEquals("article_sandbox_package_invalid", error.getCode());
    }
}
