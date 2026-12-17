package org.dromara.heron.kernel.illustration.model;

import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ModelRegistryTest {

    private static final String SCHNELL = "cloudflare-workers-ai@flux-1-schnell";
    private static final String KLEIN = "cloudflare-workers-ai@flux-2-klein-9b";
    private static final String KLEIN_4B = "cloudflare-workers-ai@flux-2-klein-4b";
    private static final String MAGPIE = "magpie@heron-image";
    private static final String TEXT_AUTHOR = "commandcode@deepseek-deepseek-v4.1-flash";
    private static final String TEXT_REVIEWER = "commandcode@z-ai-glm-5.3-flash";
    private static final String TEXT_JEV = "commandcode@typesafe-jev";

    private static CloudflareWorkersAiAdapter stubAdapter() {
        return new CloudflareWorkersAiAdapter("acct", "token",
            (url, headers, body) -> new CloudflareWorkersAiAdapter.Response(500, "{}"));
    }

    private static MagpieImageAdapter stubMagpieAdapter() {
        return new MagpieImageAdapter("http://127.0.0.1:3425/v1", "magpie",
            (url, headers, body) -> new MagpieImageAdapter.Response(500, "{}"));
    }

    /** 只回图片地址的两家（智谱 / Agnes）：桩传输回一个地址，桩下载回固定字节。 */
    private static ImageModelHttp.Response urlResponse(String url) {
        return new ImageModelHttp.Response(200, "{\"data\":[{\"url\":\"" + url + "\"}]}");
    }

    private static ImageModelHttp.Downloaded stubImage() {
        return new ImageModelHttp.Downloaded(new byte[] {1}, "image/png");
    }

    private static ZhipuImageAdapter stubZhipuAdapter() {
        return new ZhipuImageAdapter("key", (url, headers, body) -> urlResponse("https://x/z.png"),
            url -> stubImage());
    }

    private static AgnesImageAdapter stubAgnesAdapter() {
        return new AgnesImageAdapter("key", (url, headers, body) -> urlResponse("https://x/a.png"),
            url -> stubImage());
    }

    /** 异步轮询的魔搭：提交回 task_id，查询直接回成功地址。 */
    private static ModelScopeImageAdapter stubModelScopeAdapter() {
        return new ModelScopeImageAdapter("token", (url, headers, body) -> url.endsWith("/images/generations")
            ? new ImageModelHttp.Response(200, "{\"task_id\":\"t-1\",\"task_status\":\"RUNNING\"}")
            : new ImageModelHttp.Response(200,
                "{\"task_status\":\"SUCCEED\",\"output_images\":[\"https://x/m.png\"]}"),
            url -> stubImage());
    }

    private static List<ImageModelAdapter> stubAdapters() {
        return List.of(stubAdapter(), stubMagpieAdapter(), stubZhipuAdapter(), stubAgnesAdapter(),
            stubModelScopeAdapter());
    }

    private static ModelRegistry registryFor(Path dir, String filePattern) {
        ResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        return new ModelRegistry(stubAdapters(), resolver, dir.toUri().toString() + filePattern);
    }

    private static ModelRegistry registryFor(Path dir) {
        return registryFor(dir, "*.json");
    }

    private static void writeSpec(Path dir, String fileName, String id, String modality, String vendor,
                                  boolean enabled, boolean referenceImage, Integer maxSteps,
                                  String outputFormatsJson) throws IOException {
        writeSpec(dir, fileName, id, modality, vendor, "https://example.invalid/v1",
            enabled, referenceImage, maxSteps, outputFormatsJson);
    }

    private static void writeSpec(Path dir, String fileName, String id, String modality, String vendor,
                                  String baseUrl, boolean enabled, boolean referenceImage, Integer maxSteps,
                                  String outputFormatsJson) throws IOException {
        Files.createDirectories(dir);
        String json = """
            {
              "id": "%s",
              "modality": "%s",
              "vendor": "%s",
              "model": "@cf/test/model",
              "baseUrl": %s,
              "capabilities": {
                "textToImage": true,
                "referenceImage": %s,
                "maxSteps": %s,
                "outputFormats": %s,
                "builtInWatermark": false
              },
              "cost": { "unit": "neurons-per-image", "amount": 1.0, "currency": "neurons" },
              "enabled": %s
            }
            """.formatted(id, modality, vendor,
            baseUrl == null ? "null" : "\"" + baseUrl + "\"",
            referenceImage, maxSteps == null ? "null" : maxSteps, outputFormatsJson, enabled);
        Files.writeString(dir.resolve(fileName), json, StandardCharsets.UTF_8);
    }

    @Test
    void loadsBothModelFilesFromClasspath() {
        ModelRegistry registry = new ModelRegistry(stubAdapters());
        assertEquals(Set.of(SCHNELL, KLEIN, KLEIN_4B, MAGPIE, TEXT_AUTHOR, TEXT_REVIEWER, TEXT_JEV,
                "commandcode@flint-v1.1-free", "commandcode@beam-contributor-free",
                "modelscope@qwen-image-2.1-turbo", "agnes@agnes-image-2.1-flash", "zhipu@cogview-3-flash"),
            registry.registeredIds());

        IllustrationModelSpec schnell = registry.require(SCHNELL);
        assertEquals("image", schnell.modality());
        assertEquals("cloudflare-workers-ai", schnell.vendor());
        assertEquals("@cf/black-forest-labs/flux-1-schnell", schnell.model());
        assertEquals("neurons-per-image", schnell.cost().unit());
        assertEquals(172.8, schnell.cost().amount(), 1e-9);
        assertEquals("neurons", schnell.cost().currency());
        assertTrue(schnell.enabled());
        assertTrue(schnell.capabilities().textToImage());
        assertFalse(schnell.capabilities().referenceImage());
        assertEquals(8, schnell.capabilities().maxSteps());
        assertEquals(Set.of("jpeg"), schnell.capabilities().outputFormats());
        assertFalse(schnell.capabilities().builtInWatermark());

        IllustrationModelSpec klein = registry.require(KLEIN);
        assertEquals("@cf/black-forest-labs/flux-2-klein-9b", klein.model());
        assertFalse(klein.enabled());
        assertTrue(klein.capabilities().referenceImage());
        assertNull(klein.capabilities().maxSteps());
        assertEquals(Set.of("jpeg"), klein.capabilities().outputFormats());
        assertEquals(1363.64, klein.cost().amount(), 1e-9);

        IllustrationModelSpec klein4b = registry.require(KLEIN_4B);
        assertEquals("@cf/black-forest-labs/flux-2-klein-4b", klein4b.model());
        assertTrue(klein4b.enabled());
        assertFalse(klein4b.capabilities().referenceImage());
        assertNull(klein4b.capabilities().maxSteps());
        assertEquals(Set.of("jpeg"), klein4b.capabilities().outputFormats());
        assertEquals(104.2, klein4b.cost().amount(), 1e-9);

        IllustrationModelSpec magpie = registry.require(MAGPIE);
        assertEquals("image", magpie.modality());
        assertEquals("magpie", magpie.vendor());
        assertEquals("group/heron-image", magpie.model());
        assertEquals("http://127.0.0.1:3425/v1", magpie.baseUrl());
        assertEquals("https://api.cloudflare.com/client/v4", schnell.baseUrl());
        assertEquals("https://api.cloudflare.com/client/v4", klein4b.baseUrl());
        assertTrue(magpie.enabled());
        assertTrue(magpie.capabilities().textToImage());
        assertFalse(magpie.capabilities().referenceImage());
        assertNull(magpie.capabilities().maxSteps());
        assertEquals(Set.of("jpeg", "png"), magpie.capabilities().outputFormats());
    }

    @Test
    void unknownIdIsRejectedAsBusinessInputError() {
        ModelRegistry registry = new ModelRegistry(stubAdapters());
        HeronBusinessException ex = assertThrows(HeronBusinessException.class, () -> registry.require("not-registered"));
        assertEquals(400, ex.getStatus());
        assertEquals("article_image_input", ex.getCode());
    }

    @Test
    void requireChainDeduplicatesInOrder() {
        ModelRegistry registry = new ModelRegistry(stubAdapters());
        List<String> chain = registry.requireChain(" " + SCHNELL + " , " + SCHNELL + ",cloudflare-workers-ai@flux-1-schnell", "test.chain");
        assertEquals(List.of(SCHNELL), chain);
        List<String> upper = registry.requireChain("Cloudflare-Workers-AI@FLUX-1-Schnell", "test.chain");
        assertEquals(List.of(SCHNELL), upper);
    }

    @Test
    void requireChainRejectsUnknownBlankAndDisabled() {
        ModelRegistry registry = new ModelRegistry(stubAdapters());
        IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class,
            () -> registry.requireChain(SCHNELL + ",nope", "test.chain"));
        assertTrue(unknown.getMessage().contains("nope"));
        assertThrows(IllegalArgumentException.class, () -> registry.requireChain(" , ", "test.chain"));
        assertThrows(IllegalArgumentException.class, () -> registry.requireChain(null, "test.chain"));

        IllegalStateException disabled = assertThrows(IllegalStateException.class,
            () -> registry.requireChain(KLEIN, "test.chain"));
        assertTrue(disabled.getMessage().contains(KLEIN));
    }

    @Test
    void idMustMatchFileNameOrStartupFails(@TempDir Path dir) throws IOException {
        writeSpec(dir, "wrong-name.json", "other-id", "image", "cloudflare-workers-ai",
            true, false, 8, "[\"jpeg\"]");
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> registryFor(dir));
        assertTrue(ex.getMessage().contains("不一致"));
    }

    @Test
    void duplicateIdFailsStartup(@TempDir Path dir) throws IOException {
        writeSpec(dir.resolve("a"), "dup.json", "dup", "image", "cloudflare-workers-ai",
            true, false, 8, "[\"jpeg\"]");
        writeSpec(dir.resolve("b"), "dup.json", "dup", "image", "cloudflare-workers-ai",
            true, false, 8, "[\"jpeg\"]");
        IllegalStateException ex = assertThrows(IllegalStateException.class,
            () -> registryFor(dir, "*/*.json"));
        assertTrue(ex.getMessage().contains("重复"));
    }

    @Test
    void unknownVendorFailsStartup(@TempDir Path dir) throws IOException {
        writeSpec(dir, "ghost.json", "ghost", "image", "ghost-vendor",
            true, false, 8, "[\"jpeg\"]");
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> registryFor(dir));
        assertTrue(ex.getMessage().contains("ghost-vendor"));
    }

    @Test
    void unknownModalityFailsStartup(@TempDir Path dir) throws IOException {
        writeSpec(dir, "video-model.json", "video-model", "video", "cloudflare-workers-ai",
            true, false, 8, "[\"jpeg\"]");
        assertThrows(IllegalStateException.class, () -> registryFor(dir));
    }

    @Test
    void textModelsRegisterButCannotEnterImageChain() {
        ModelRegistry registry = new ModelRegistry(stubAdapters());
        assertEquals("deepseek/deepseek-v4.1-flash", registry.textModelByRole("author").orElseThrow().model());
        assertEquals("typesafe/jev", registry.textModelByRole("jev").orElseThrow().model());
        assertEquals("z-ai/glm-5.3-flash", registry.textModelByRole("reviewer").orElseThrow().model());
        assertFalse(registry.imageIds().contains(TEXT_JEV));
        assertThrows(IllegalArgumentException.class, () -> registry.requireChain(TEXT_JEV, "test.chain"));
        assertThrows(HeronBusinessException.class, () -> registry.require(TEXT_AUTHOR));
    }

    @Test
    void capabilityOverreachFailsStartupForEnabledModels(@TempDir Path dir) throws IOException {
        writeSpec(dir, "ref.json", "ref", "image", "cloudflare-workers-ai",
            true, true, 8, "[\"jpeg\"]");
        IllegalStateException reference = assertThrows(IllegalStateException.class, () -> registryFor(dir));
        assertTrue(reference.getMessage().contains("参考图"));
        Files.delete(dir.resolve("ref.json"));

        writeSpec(dir, "steps.json", "steps", "image", "cloudflare-workers-ai",
            true, false, 9, "[\"jpeg\"]");
        IllegalStateException maxSteps = assertThrows(IllegalStateException.class, () -> registryFor(dir));
        assertTrue(maxSteps.getMessage().contains("maxSteps"));
        Files.delete(dir.resolve("steps.json"));

        writeSpec(dir, "png.json", "png", "image", "cloudflare-workers-ai",
            true, false, 8, "[\"png\"]");
        IllegalStateException format = assertThrows(IllegalStateException.class, () -> registryFor(dir));
        assertTrue(format.getMessage().contains("png"));
        Files.delete(dir.resolve("png.json"));

        writeSpec(dir, "nobase.json", "nobase", "image", "cloudflare-workers-ai",
            null, true, false, 8, "[\"jpeg\"]");
        IllegalStateException missingBase = assertThrows(IllegalStateException.class, () -> registryFor(dir));
        assertTrue(missingBase.getMessage().contains("baseUrl"));
    }

    @Test
    void orderByQualitySortsDescendingAndKeepsConfigOrderOnTies() {
        ModelRegistry registry = new ModelRegistry(stubAdapters());
        List<String> ordered = registry.orderByQuality(List.of("zhipu@cogview-3-flash", MAGPIE, KLEIN_4B,
            "modelscope@qwen-image-2.1-turbo", SCHNELL, "agnes@agnes-image-2.1-flash"));

        assertEquals("modelscope@qwen-image-2.1-turbo", ordered.getFirst());
        assertEquals("zhipu@cogview-3-flash", ordered.getLast());
        // 未登记 id 按最低分排最后，且不影响已登记模型互相的顺序
        assertEquals(List.of("modelscope@qwen-image-2.1-turbo", MAGPIE, "agnes@agnes-image-2.1-flash", KLEIN_4B,
            SCHNELL, "zhipu@cogview-3-flash"), ordered);

        List<String> withUnknown = registry.orderByQuality(List.of("nope", MAGPIE));
        assertEquals(List.of(MAGPIE, "nope"), withUnknown);
    }

    @Test
    void qualityScoreOutOfRangeFailsStartup(@TempDir Path dir) throws IOException {
        writeSpec(dir, "bad-quality.json", "bad-quality", "image", "cloudflare-workers-ai",
            true, false, 8, "[\"jpeg\"]");
        Path file = dir.resolve("bad-quality.json");
        Files.writeString(file, Files.readString(file, StandardCharsets.UTF_8).replace("\"enabled\": true",
            "\"quality\": {\"score\": 120}, \"enabled\": true"), StandardCharsets.UTF_8);

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> registryFor(dir));
        assertTrue(ex.getMessage().contains("quality.score"));
    }

    @Test
    void disabledModelSkipsCapabilityOverreachCheck(@TempDir Path dir) throws IOException {
        writeSpec(dir, "future.json", "future", "image", "cloudflare-workers-ai",
            false, true, 99, "[\"png\"]");
        ModelRegistry registry = registryFor(dir);
        assertTrue(registry.registeredIds().contains("future"));
        assertFalse(registry.require("future").enabled());
    }

    @Test
    void textModelDeclaresReasoningEffortWithinOptions() {
        ModelRegistry registry = new ModelRegistry(stubAdapters());
        IllustrationModelSpec author = registry.textModelByRole("author").orElseThrow();

        assertEquals("high", author.reasoning().effort());
        assertEquals(List.of("off", "low", "high", "max"), author.reasoning().options());
        assertEquals("high", registry.textReasoningEffort("deepseek/deepseek-v4.1-flash").orElseThrow());
        assertEquals("high", registry.textReasoningEffort("z-ai/glm-5.3-flash").orElseThrow());
        assertTrue(registry.textReasoningEffort("typesafe/jev").isEmpty());
        assertTrue(registry.textReasoningEffort(null).isEmpty());
    }

    @Test
    void reasoningEffortOutsideOptionsFailsStartup(@TempDir Path dir) throws IOException {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("author.json"), """
            {
              "id": "author",
              "modality": "text",
              "vendor": "commandcode",
              "model": "deepseek/deepseek-v4.1-flash",
              "role": "author",
              "baseUrl": "https://example.invalid/v1",
              "capabilities": { "chatCompletions": true },
              "cost": { "unit": "provider-billing", "amount": 0, "currency": "USD" },
              "reasoning": { "options": ["off", "low"], "effort": "max" },
              "enabled": true
            }
            """, StandardCharsets.UTF_8);

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> registryFor(dir));
        assertTrue(ex.getMessage().contains("reasoning.effort"));
    }
}
