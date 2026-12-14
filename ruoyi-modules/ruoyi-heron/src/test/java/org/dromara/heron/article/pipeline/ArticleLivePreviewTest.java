package org.dromara.heron.article.pipeline;

import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.intake.source.ApacheNewsTransport;
import org.dromara.heron.intake.source.NewsSourceFetcher;
import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.dromara.heron.kernel.support.ProductionUsageService;
import org.dromara.system.api.ConfigService;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 发布前真跑：真实热点正文 → 真实模型 → 真图源 → 组装包。
 *
 * <p>只在显式打开时执行，避免普通单测出网和产生模型费用：
 * {@code mvn -pl ruoyi-modules/ruoyi-heron -Dtest=ArticleLivePreviewTest -Dheron.article.live=true test}</p>
 */
class ArticleLivePreviewTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String URL = System.getProperty("heron.article.url", "https://www.ithome.com/1/036/814.htm");
    private static final String TITLE = System.getProperty("heron.article.topic",
        "特斯拉汽车充电站虚拟排队系统在美国实际投用遇阻，部分车主素质不佳导致插队问题频发");

    @Test
    void generateAPreviewBundle() throws Exception {
        assumeTrue(Boolean.getBoolean("heron.article.live"), "需要 -Dheron.article.live=true 才执行真实出网");

        Map<String, String> env = dotenv(Path.of(System.getProperty("heron.env", "D:/zhoupei/heron/.env")));
        assertTrue(env.containsKey("HERON_REAL_MODEL_KEY"), "缺少 HERON_REAL_MODEL_KEY，检查 heron.env 指向");
        ConfigService config = mock(ConfigService.class);
        when(config.getConfigValue("heron.model.base-url")).thenReturn(env.get("HERON_REAL_MODEL_BASE"));
        when(config.getConfigValue("heron.model.name")).thenReturn(env.getOrDefault("HERON_REAL_MODEL", ArticleAutoContent.MODEL));
        when(config.getConfigValue("heron.model.api-key")).thenReturn(env.get("HERON_REAL_MODEL_KEY"));
        Environment spring = mock(Environment.class);
        when(spring.getProperty(anyString())).thenReturn(null);

        try (ApacheNewsTransport transport = new ApacheNewsTransport()) {
            OpenAiModelClient llm = new OpenAiModelClient(config, spring, mock(ProductionUsageService.class));
            ArticleImageSources images = new ArticleImageSources(transport, "", "");
            ArticleAutoContent content = new ArticleAutoContent(llm, images);

            HeronNewsProperties properties = new HeronNewsProperties();
            properties.setAllowedHosts(List.of(URI.create(URL).getHost()));
            NewsSourceFetcher fetcher = new NewsSourceFetcher(transport, transport, properties);
            NewsArticleBody body = fetcher.fetchArticle(URI.create(URL), true, ArticleAutoRunner.ARTICLE_MAX_HTML_CODE_POINTS);
            assertTrue(body.html().contains("post_content"), "应取到原站正文页");

            var draft = content.generate(TITLE, body, ".post_content", "openverse");
            byte[] zip = new ArticleBundleService(images).build(draft.article(), draft.picks(), draft.qualityReport());

            Path out = Path.of(System.getProperty("heron.article.out", "target/article-live")).toAbsolutePath();
            Files.createDirectories(out);
            Files.write(out.resolve("article.zip"), zip);
            Path bundle = out.resolve("bundle");
            Files.createDirectories(bundle);
            unzip(zip, bundle);
            Files.writeString(out.resolve("quality-report.json"),
                JSON.writerWithDefaultPrettyPrinter().writeValueAsString(draft.qualityReport()), StandardCharsets.UTF_8);
            Files.writeString(out.resolve("article.json"),
                JSON.writerWithDefaultPrettyPrinter().writeValueAsString(draft.article()), StandardCharsets.UTF_8);

            assertEquals("heron-article-quality/1", draft.qualityReport().path("schema").asString());
            assertTrue(draft.qualityReport().path("scores").path("pass").asBoolean());
            System.out.println("ARTICLE_OUT=" + out);
            System.out.println("TITLE=" + draft.article().path("title").asString());
            System.out.println("SCORE=" + draft.qualityReport().path("scores").path("combined").asInt());
        }
    }

    private static void unzip(byte[] zip, Path target) throws Exception {
        try (var in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (var entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                Path path = target.resolve(entry.getName()).normalize();
                if (!path.startsWith(target)) throw new IllegalStateException("ZIP 路径越界");
                if (entry.isDirectory()) {
                    Files.createDirectories(path);
                    continue;
                }
                Files.createDirectories(path.getParent());
                Files.write(path, in.readAllBytes());
            }
        }
    }

    private static Map<String, String> dotenv(Path path) throws Exception {
        Map<String, String> values = new LinkedHashMap<>();
        if (!Files.isRegularFile(path)) return values;
        for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
            String value = line.strip();
            int equal = value.indexOf('=');
            if (value.isEmpty() || value.startsWith("#") || equal <= 0) continue;
            values.put(value.substring(0, equal).strip(), value.substring(equal + 1).strip());
        }
        return values;
    }
}
