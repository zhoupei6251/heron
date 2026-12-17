package org.dromara.heron.kernel.illustration.model;

import org.dromara.heron.article.image.IllustrationSource;
import org.dromara.heron.config.properties.ArticleAutoProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.kernel.illustration.IllustrationBrief;
import org.dromara.heron.kernel.illustration.canvas.CanvasComposer;
import org.dromara.heron.kernel.illustration.gate.IllustrationGate;
import org.dromara.heron.kernel.illustration.prompt.IllustrationPromptBuilder;
import org.dromara.heron.kernel.illustration.style.StyleCardRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.redisson.api.RedissonClient;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 生图模型准入门槛回归：quality.score 缺失或低于门槛的模型不进默认候选链并记日志，
 * 准入门槛可配置，默认链全被过滤时保持既有降级语义（503 illustration_model_failed）。
 */
@ExtendWith(OutputCaptureExtension.class)
class IllustrationModelAdmissionRegressionTest {

    private static final String VENDOR = "cloudflare-workers-ai";

    private static final class StubAdapter implements ImageModelAdapter {
        int calls;
        byte[] image = new byte[] {1};

        @Override
        public String vendor() {
            return VENDOR;
        }

        @Override
        public boolean configured() {
            return true;
        }

        @Override
        public synchronized ImageModelResult generate(ImageModelRequest request) {
            calls++;
            return new ImageModelResult(image, "image/png", request.modelId(), request.seed());
        }
    }

    @Test
    void admittedChainFiltersLowAndMissingQualityAndSortsByScoreDescending(@TempDir Path dir,
                                                                           CapturedOutput output) throws IOException {
        writeSpec(dir, "high", 88, true);
        writeSpec(dir, "mid", 72, true);
        writeSpec(dir, "low", 45, true);
        writeSpec(dir, "missing", null, true);
        writeSpec(dir, "disabled", 90, false);
        ModelRegistry registry = registry(dir, new StubAdapter());

        List<String> chain = registry.admittedChain(List.of("low", "disabled", "mid", "missing", "high"), 60);

        assertEquals(List.of("high", "mid"), chain);
        assertTrue(output.getOut().contains("modelId=low score=45 threshold=60 reason=低于门槛"), output.getOut());
        assertTrue(output.getOut().contains("modelId=missing score=null threshold=60 reason=缺少质量评分"), output.getOut());
        assertTrue(output.getOut().contains("modelId=disabled score=90 threshold=60 reason=未启用"), output.getOut());
    }

    @Test
    void thresholdIsConfigurableAndZeroKeepsLegacyQualityBehavior(@TempDir Path dir) throws IOException {
        writeSpec(dir, "high", 88, true);
        writeSpec(dir, "low", 45, true);
        writeSpec(dir, "missing", null, true);
        writeSpec(dir, "disabled", 90, false);
        ModelRegistry registry = registry(dir, new StubAdapter());

        assertEquals(List.of("high", "low"),
            registry.admittedChain(List.of("low", "high", "missing", "disabled"), 40));
        assertEquals(List.of("high", "low", "missing"),
            registry.admittedChain(List.of("low", "missing", "high"), 0));
        assertEquals(List.of(), registry.admittedChain(List.of("high", "low", "missing"), 100));
        // 未登记 id 交给调用方按不可用跳过，不在这里静默删掉配置。
        assertEquals(List.of("unknown"), registry.admittedChain(List.of("unknown"), 60));
    }

    @Test
    void articleAutoPropertiesDefaultThresholdIs60AndConfigurable() {
        ArticleAutoProperties policy = new ArticleAutoProperties();
        assertEquals(60, policy.getIllustrationMinQualityScore());
        policy.setIllustrationMinQualityScore(45);
        assertEquals(45, policy.getIllustrationMinQualityScore());
    }

    @Test
    void illustrationSourceAppliesThresholdAndKeepsDegradationSemantics(@TempDir Path dir) throws IOException {
        writeSpec(dir, "low-only", 45, true);
        StubAdapter adapter = new StubAdapter();
        adapter.image = validRawPng();
        ModelRegistry registry = registry(dir, adapter);
        ArticleAutoProperties policy = new ArticleAutoProperties();
        policy.setIllustrationModels("low-only");
        IllustrationSource source = new IllustrationSource(new StyleCardRegistry(), registry,
            new ImageModelGateway(registry), new IllustrationPromptBuilder(), new IllustrationGate(),
            new CanvasComposer(new Font("SansSerif", Font.PLAIN, 34)), policy, (RedissonClient) null);
        IllustrationBrief brief = new IllustrationBrief("plain-sketch", "两台设备同步文件", "流程",
            "两台设备之间用中转箭头连接", List.of("desktop", "tablet"), List.of("本机", "云端"), 42L);

        // 默认门槛 60：45 分模型被过滤，链清空时按模型链失败降级，不调用厂商。
        HeronBusinessException filtered = assertThrows(HeronBusinessException.class,
            () -> source.generate(brief, "第 1 段", source.openBudget(1)));
        assertEquals(503, filtered.getStatus());
        assertEquals("illustration_model_failed", filtered.getCode());
        assertTrue(filtered.getMessage().contains("low-only"));
        assertTrue(filtered.getMessage().contains("illustration-min-quality-score=60"));
        assertEquals(0, adapter.calls);

        // 门槛可配置：降到 45 后同一模型可正常生成。
        policy.setIllustrationMinQualityScore(45);
        var generated = source.generate(brief, "第 1 段", source.openBudget(1));
        assertEquals("low-only", generated.provenance().modelId());
        assertEquals(2, adapter.calls);
        assertEquals(1920, generated.width());
        assertEquals(1080, generated.height());

        // 关闭开关 / 空链 / 未登记模型维持既有语义。
        policy.setIllustrationEnabled(false);
        HeronBusinessException disabled = assertThrows(HeronBusinessException.class,
            () -> source.generate(brief, "第 1 段", source.openBudget(1)));
        assertEquals("illustration_disabled", disabled.getCode());
        policy.setIllustrationEnabled(true);

        policy.setIllustrationModels(" , ");
        HeronBusinessException empty = assertThrows(HeronBusinessException.class,
            () -> source.generate(brief, "第 1 段", source.openBudget(1)));
        assertEquals(409, empty.getStatus());
        assertEquals("illustration_config_invalid", empty.getCode());

        int callsBefore = adapter.calls;
        policy.setIllustrationModels("not-registered");
        HeronBusinessException unknown = assertThrows(HeronBusinessException.class,
            () -> source.generate(brief, "第 1 段", source.openBudget(1)));
        assertEquals(503, unknown.getStatus());
        assertEquals("illustration_model_failed", unknown.getCode());
        assertEquals(callsBefore, adapter.calls);
    }

    private static ModelRegistry registry(Path dir, ImageModelAdapter adapter) {
        return new ModelRegistry(List.of(adapter), new PathMatchingResourcePatternResolver(),
            dir.toUri().toString() + "*.json");
    }

    private static void writeSpec(Path dir, String id, Integer score, boolean enabled) throws IOException {
        Files.createDirectories(dir);
        String quality = score == null ? "" : "  \"quality\": {\"score\": " + score
            + ", \"note\": \"test\", \"measuredAt\": \"2026-12-16\"},\n";
        String json = "{\n"
            + "  \"id\": \"" + id + "\",\n"
            + "  \"modality\": \"image\",\n"
            + "  \"vendor\": \"" + VENDOR + "\",\n"
            + "  \"model\": \"@cf/test/" + id + "\",\n"
            + "  \"baseUrl\": \"https://example.invalid/v1\",\n"
            + "  \"capabilities\": {\n"
            + "    \"textToImage\": true,\n"
            + "    \"referenceImage\": false,\n"
            + "    \"maxSteps\": 8,\n"
            + "    \"outputFormats\": [\"jpeg\"],\n"
            + "    \"builtInWatermark\": false\n"
            + "  },\n"
            + quality
            + "  \"cost\": { \"unit\": \"neurons-per-image\", \"amount\": 1.0, \"currency\": \"neurons\" },\n"
            + "  \"enabled\": " + enabled + "\n"
            + "}\n";
        Files.writeString(dir.resolve(id + ".json"), json, StandardCharsets.UTF_8);
    }

    private static byte[] validRawPng() throws IOException {
        BufferedImage image = new BufferedImage(200, 200, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, 200, 200);
            g.setColor(new Color(30, 30, 30));
            g.fillRect(50, 60, 100, 80);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
