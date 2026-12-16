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
    private static final String TEXT_AUTHOR = "commandcode@deepseek-deepseek-v4.1-flash";
    private static final String TEXT_REVIEWER = "commandcode@z-ai-glm-5.3-flash";
    private static final String TEXT_JEV = "commandcode@typesafe-jev";

    private static CloudflareWorkersAiAdapter stubAdapter() {
        return new CloudflareWorkersAiAdapter("acct", "token",
            (url, headers, body) -> new CloudflareWorkersAiAdapter.Response(500, "{}"));
    }

    private static ModelRegistry registryFor(Path dir, String filePattern) {
        ResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        return new ModelRegistry(List.of(stubAdapter()), resolver, dir.toUri().toString() + filePattern);
    }

    private static ModelRegistry registryFor(Path dir) {
        return registryFor(dir, "*.json");
    }

    private static void writeSpec(Path dir, String fileName, String id, String modality, String vendor,
                                  boolean enabled, boolean referenceImage, Integer maxSteps,
                                  String outputFormatsJson) throws IOException {
        Files.createDirectories(dir);
        String json = """
            {
              "id": "%s",
              "modality": "%s",
              "vendor": "%s",
              "model": "@cf/test/model",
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
            """.formatted(id, modality, vendor, referenceImage,
            maxSteps == null ? "null" : maxSteps, outputFormatsJson, enabled);
        Files.writeString(dir.resolve(fileName), json, StandardCharsets.UTF_8);
    }

    @Test
    void loadsBothModelFilesFromClasspath() {
        ModelRegistry registry = new ModelRegistry(List.of(stubAdapter()));
        assertEquals(Set.of(SCHNELL, KLEIN, KLEIN_4B, TEXT_AUTHOR, TEXT_REVIEWER, TEXT_JEV), registry.registeredIds());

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
    }

    @Test
    void unknownIdIsRejectedAsBusinessInputError() {
        ModelRegistry registry = new ModelRegistry(List.of(stubAdapter()));
        HeronBusinessException ex = assertThrows(HeronBusinessException.class, () -> registry.require("not-registered"));
        assertEquals(400, ex.getStatus());
        assertEquals("article_image_input", ex.getCode());
    }

    @Test
    void requireChainDeduplicatesInOrder() {
        ModelRegistry registry = new ModelRegistry(List.of(stubAdapter()));
        List<String> chain = registry.requireChain(" " + SCHNELL + " , " + SCHNELL + ",cloudflare-workers-ai@flux-1-schnell", "test.chain");
        assertEquals(List.of(SCHNELL), chain);
        List<String> upper = registry.requireChain("Cloudflare-Workers-AI@FLUX-1-Schnell", "test.chain");
        assertEquals(List.of(SCHNELL), upper);
    }

    @Test
    void requireChainRejectsUnknownBlankAndDisabled() {
        ModelRegistry registry = new ModelRegistry(List.of(stubAdapter()));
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
        ModelRegistry registry = new ModelRegistry(List.of(stubAdapter()));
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
    }

    @Test
    void disabledModelSkipsCapabilityOverreachCheck(@TempDir Path dir) throws IOException {
        writeSpec(dir, "future.json", "future", "image", "cloudflare-workers-ai",
            false, true, 99, "[\"png\"]");
        ModelRegistry registry = registryFor(dir);
        assertTrue(registry.registeredIds().contains("future"));
        assertFalse(registry.require("future").enabled());
    }
}
