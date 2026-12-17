package org.dromara.heron.article.image;

import org.dromara.heron.config.properties.ArticleAutoProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.kernel.illustration.IllustrationBrief;
import org.dromara.heron.kernel.illustration.canvas.CanvasComposer;
import org.dromara.heron.kernel.illustration.gate.IllustrationGate;
import org.dromara.heron.kernel.illustration.model.ImageModelAdapter;
import org.dromara.heron.kernel.illustration.model.ImageModelGateway;
import org.dromara.heron.kernel.illustration.model.ImageModelRequest;
import org.dromara.heron.kernel.illustration.model.ImageModelResult;
import org.dromara.heron.kernel.illustration.model.ModelRegistry;
import org.dromara.heron.kernel.illustration.prompt.IllustrationPromptBuilder;
import org.dromara.heron.kernel.illustration.style.StyleCardRegistry;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** 文章线插画生成链单测：桩适配器，不依赖真实网络与 Redis。 */
class IllustrationSourceTest {

    private static final String MODEL_ID = "cloudflare-workers-ai@flux-2-klein-4b";

    /** 桩适配器：候选并发执行，计数与收集都同步；出图结果按 seed 决定，避免依赖调用先后。 */
    private static final class RecordingAdapter implements ImageModelAdapter {
        int calls;
        boolean configured = true;
        final List<Long> seeds = new ArrayList<>();
        final List<String> prompts = new ArrayList<>();
        byte[] fallback;
        /** 这些 seed 返回空白图，用于稳定地触发机检不过。 */
        final Set<Long> blankSeeds = new HashSet<>();

        @Override
        public String vendor() {
            return "cloudflare-workers-ai";
        }

        @Override
        public boolean configured() {
            return configured;
        }

        @Override
        public synchronized ImageModelResult generate(ImageModelRequest request) {
            calls++;
            seeds.add(request.seed());
            prompts.add(request.prompt());
            byte[] image = blankSeeds.contains(request.seed()) ? blankWhitePngQuietly() : fallback;
            return new ImageModelResult(image, "image/png", request.modelId(), request.seed());
        }

        synchronized List<Long> sortedSeeds() {
            List<Long> copy = new ArrayList<>(seeds);
            copy.sort(Long::compareTo);
            return copy;
        }
    }

    private static IllustrationSource source(RecordingAdapter adapter, ArticleAutoProperties policy) {
        var registry = new ModelRegistry(List.of(adapter, magpieStub(), stubVendor("agnes"),
            stubVendor("modelscope"), stubVendor("zhipu")));
        return new IllustrationSource(new StyleCardRegistry(), registry, new ImageModelGateway(registry),
            new IllustrationPromptBuilder(), new IllustrationGate(),
            new CanvasComposer(new Font("SansSerif", Font.PLAIN, 34)), policy, (RedissonClient) null);
    }

    /** 类路径模型注册表要求每个已登记 vendor 都有适配器；magpie 模型本测试不使用，只占位。 */
    private static ImageModelAdapter magpieStub() {
        return new ImageModelAdapter() {
            @Override
            public String vendor() {
                return "magpie";
            }

            @Override
            public boolean configured() {
                return false;
            }

            @Override
            public Set<String> supportedOutputFormats() {
                return Set.of("jpeg", "png");
            }

            @Override
            public ImageModelResult generate(ImageModelRequest request) {
                throw new UnsupportedOperationException("stub");
            }
        };
    }

    /** 只满足注册表「每个已登记厂商都要有适配器」的要求；本测试不使用这些厂商。 */
    private static ImageModelAdapter stubVendor(String vendor) {
        return new ImageModelAdapter() {
            @Override
            public String vendor() {
                return vendor;
            }

            @Override
            public boolean configured() {
                return false;
            }

            @Override
            public Set<String> supportedOutputFormats() {
                return Set.of("jpeg", "png");
            }

            @Override
            public ImageModelResult generate(ImageModelRequest request) {
                throw new UnsupportedOperationException("stub");
            }
        };
    }

    private static ArticleAutoProperties policy() {
        var policy = new ArticleAutoProperties();
        policy.setIllustrationModels(MODEL_ID);
        return policy;
    }

    private static IllustrationBrief brief(long seed, String anchor) {
        return new IllustrationBrief("plain-sketch", anchor, "流程",
            "两台设备之间用中转箭头连接", List.of("desktop", "tablet"), List.of("本机", "云端"), seed);
    }

    @Test
    void generatesComposedPngWithLabelsProvenanceAndLoadableResult() throws IOException {
        var adapter = new RecordingAdapter();
        adapter.fallback = validRawPng();
        var source = source(adapter, policy());

        var generated = source.generate(brief(42L, "两台设备同步文件"), "第 1 段", source.openBudget(1));

        assertEquals(1920, generated.width());
        assertEquals(1080, generated.height());
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(generated.png()));
        assertNotNull(decoded);
        assertEquals(1920, decoded.getWidth());
        assertEquals(1080, decoded.getHeight());
        assertEquals(List.of("本机", "云端"), generated.labels());
        assertEquals(MODEL_ID, generated.provenance().modelId());
        assertEquals("cloudflare-workers-ai", generated.provenance().vendor());
        assertEquals("plain-sketch", generated.provenance().styleCard());
        assertEquals("1", generated.provenance().styleCardVersion());
        assertEquals(42L, generated.provenance().seed());
        assertNotNull(Instant.parse(generated.provenance().generatedAt()));
        assertTrue(generated.provenance().prompt().toLowerCase().contains("no text"));
        assertEquals(List.of(42L, 43L), adapter.sortedSeeds(), "2 张候选应使用不同 seed");
        assertEquals(2, adapter.calls);

        var loaded = source.load(generated.id());
        assertEquals(IllustrationSource.PROVIDER, loaded.provider());
        assertEquals("GENERATED", loaded.license());
        assertEquals("image/png", loaded.mediaType());
        assertArrayEquals(generated.png(), loaded.bytes());
        assertNotNull(loaded.generated());
        assertEquals(generated.provenance().seed(), loaded.generated().seed());
        var candidate = source.candidate(generated);
        assertEquals(IllustrationSource.PROVIDER, candidate.provider());
        assertEquals("GENERATED", candidate.license());
        assertEquals(generated.id(), candidate.id());
    }

    @Test
    void retriesOnceWithNewSeedWhenGateFails() throws IOException {
        var adapter = new RecordingAdapter();
        adapter.blankSeeds.add(42L);
        adapter.fallback = validRawPng();
        var source = source(adapter, policy());

        var generated = source.generate(brief(42L, "重试后通过"), "第 2 段", source.openBudget(1));

        // 候选 0（seed 42）首轮不过闸，重试 seed 1042 通过；候选 1（seed 43）首轮即通过。
        assertEquals(1042L, generated.provenance().seed());
        assertEquals(List.of(42L, 43L, 1042L), adapter.sortedSeeds());
        assertEquals(3, adapter.calls);
    }

    @Test
    void gateFailuresExhaustRetriesAndReportWhichGateRejected() throws IOException {
        var adapter = new RecordingAdapter();
        adapter.fallback = blankWhitePng();
        var source = source(adapter, policy());

        var error = assertThrows(HeronBusinessException.class,
            () -> source.generate(brief(42L, "全不过闸"), "第 2 段", source.openBudget(1)));

        assertEquals("illustration_gate_failed", error.getCode());
        assertTrue(error.getMessage().contains("第 2 段"));
        assertTrue(error.getMessage().contains("plain-sketch@1"));
        assertTrue(error.getMessage().contains("inkRatio"));
        assertEquals(4, adapter.calls, "2 张候选各重试 1 次");
    }

    @Test
    void dailyBudgetExceededFailsBeforeCallingModel() throws IOException {
        var adapter = new RecordingAdapter();
        adapter.fallback = validRawPng();
        var policy = policy();
        policy.setIllustrationDailyNeurons(1.0);
        var source = source(adapter, policy);

        var error = assertThrows(HeronBusinessException.class,
            () -> source.generate(brief(42L, "超每日额度"), "第 4 段", source.openBudget(1)));

        assertEquals("illustration_budget_exceeded", error.getCode());
        assertTrue(error.getMessage().contains("每日额度超限"));
        assertEquals(0, adapter.calls);
    }

    @Test
    void articleBudgetCapsCallsAcrossConceptSegments() throws IOException {
        var adapter = new RecordingAdapter();
        adapter.fallback = validRawPng();
        var source = source(adapter, policy());
        var budget = source.openBudget(1);
        assertEquals(4, budget.maxCalls());

        source.generate(brief(1L, "第一段"), "第 1 段", budget);
        source.generate(brief(2L, "第二段"), "第 2 段", budget);
        var error = assertThrows(HeronBusinessException.class,
            () -> source.generate(brief(3L, "第三段"), "第 3 段", budget));

        assertEquals("illustration_budget_exceeded", error.getCode());
        assertTrue(error.getMessage().contains("每篇生成上限超限"));
        assertEquals(4, budget.used());
        assertEquals(4, adapter.calls);
    }

    @Test
    void missingCredentialsFailsWithoutCallingAdapter() {
        var adapter = new RecordingAdapter();
        adapter.configured = false;
        adapter.fallback = new byte[] {1};
        var source = source(adapter, policy());

        var error = assertThrows(HeronBusinessException.class,
            () -> source.generate(brief(42L, "缺凭据"), "第 5 段", source.openBudget(1)));

        assertEquals("illustration_model_failed", error.getCode());
        assertEquals(503, error.getStatus());
        assertTrue(error.getMessage().contains("第 5 段"));
        assertTrue(error.getMessage().contains("未配置凭据"));
        assertEquals(0, adapter.calls);
    }

    @Test
    void disabledSwitchRejectsGeneration() {
        var adapter = new RecordingAdapter();
        var policy = policy();
        policy.setIllustrationEnabled(false);
        var source = source(adapter, policy);

        var error = assertThrows(HeronBusinessException.class,
            () -> source.generate(brief(42L, "关闭"), "第 1 段", source.openBudget(1)));

        assertEquals("illustration_disabled", error.getCode());
        assertEquals(0, adapter.calls);
    }

    @Test
    void modelFamilyPrefersFluxFromModelIdAndFallsBackToConfiguredDefault() {
        assertEquals("flux", IllustrationSource.modelFamily(MODEL_ID, "default"));
        assertEquals("default", IllustrationSource.modelFamily("vendor@other-model", ""));
        assertEquals("zh", IllustrationSource.modelFamily("vendor@other-model", "zh"));
    }

    @Test
    void unknownStyleCardIsRejectedWithNamedCodeBeforeCallingModel() {
        var adapter = new RecordingAdapter();
        var source = source(adapter, policy());
        var brief = new IllustrationBrief("ghost-style", "两台设备同步文件", "流程",
            "两台设备之间用中转箭头连接", List.of("desktop", "tablet"), List.of("本机"), 42L);

        var error = assertThrows(HeronBusinessException.class,
            () -> source.generate(brief, "第 1 段", source.openBudget(1)));

        assertEquals("article_illustration_style_card_unknown", error.getCode());
        assertEquals(0, adapter.calls);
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
        return png(image);
    }

    /** 桩适配器内部调用：生成空白图；失败时返回空字节，由机检闸判格式不过。 */
    private static byte[] blankWhitePngQuietly() {
        try {
            return blankWhitePng();
        } catch (IOException e) {
            return new byte[0];
        }
    }

    private static byte[] blankWhitePng() throws IOException {
        BufferedImage image = new BufferedImage(200, 200, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, 200, 200);
        } finally {
            g.dispose();
        }
        return png(image);
    }

    private static byte[] png(BufferedImage image) throws IOException {
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
