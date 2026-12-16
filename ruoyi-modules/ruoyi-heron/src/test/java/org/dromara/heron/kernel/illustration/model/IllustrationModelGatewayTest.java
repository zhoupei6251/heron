package org.dromara.heron.kernel.illustration.model;

import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class IllustrationModelGatewayTest {

    private static final String MODEL_ID = "cloudflare-workers-ai@flux-1-schnell";

    private static final class RecordingAdapter implements ImageModelAdapter {
        int calls;
        ImageModelRequest last;
        boolean configured = true;
        HeronBusinessException failure;

        @Override
        public String vendor() {
            return "cloudflare-workers-ai";
        }

        @Override
        public boolean configured() {
            return configured;
        }

        @Override
        public ImageModelResult generate(ImageModelRequest request) {
            calls++;
            last = request;
            if (failure != null) throw failure;
            return new ImageModelResult(new byte[] {7}, "image/jpeg", request.modelId(), request.seed());
        }
    }

    private static IllustrationModelSpec spec(String id, boolean enabled) {
        return new IllustrationModelSpec(id, "image", "cloudflare-workers-ai", "@cf/black-forest-labs/flux-1-schnell",
            null, "https://api.cloudflare.com/client/v4",
            new IllustrationModelSpec.Capabilities(true, false, 8, Set.of("jpeg"), false),
            new IllustrationModelSpec.Cost("neurons-per-image", 57.6, "neurons"), enabled);
    }

    private static ImageModelGateway gateway(RecordingAdapter adapter, IllustrationModelSpec... specs) {
        return new ImageModelGateway(new ModelRegistry(List.of(adapter), specs));
    }

    @Test
    void selectsVendorAdapterAndPassesPromptAndSeed() {
        RecordingAdapter adapter = new RecordingAdapter();
        ImageModelGateway gateway = gateway(adapter, spec(MODEL_ID, true));
        ImageModelResult result = gateway.generate(MODEL_ID, "draw a flow chart", 123L);

        assertEquals(1, adapter.calls);
        assertEquals(MODEL_ID, adapter.last.modelId());
        assertEquals("@cf/black-forest-labs/flux-1-schnell", adapter.last.model());
        assertEquals("https://api.cloudflare.com/client/v4", adapter.last.baseUrl());
        assertEquals("draw a flow chart", adapter.last.prompt());
        assertEquals(123L, adapter.last.seed());
        assertEquals("jpeg", adapter.last.outputFormat());
        assertNull(adapter.last.steps());
        assertArrayEquals(new byte[] {7}, result.image());
        assertEquals(MODEL_ID, result.modelId());
        assertEquals(123L, result.seed());
    }

    @Test
    void rejectsDisabledModel() {
        RecordingAdapter adapter = new RecordingAdapter();
        IllustrationModelSpec disabled = new IllustrationModelSpec("future-model", "image", "cloudflare-workers-ai",
            "@cf/black-forest-labs/flux-2-klein-9b",
            new IllustrationModelSpec.Capabilities(true, false, null, Set.of("jpeg"), false),
            new IllustrationModelSpec.Cost("neurons-per-image", 1363.64, "neurons"), false);
        ImageModelGateway gateway = gateway(adapter, disabled);
        IllegalStateException ex = assertThrows(IllegalStateException.class,
            () -> gateway.generate("future-model", "prompt", 1L));
        assertTrue(ex.getMessage().contains("future-model"));
        assertEquals(0, adapter.calls);
    }

    @Test
    void rejectsUnconfiguredVendorWith503() {
        RecordingAdapter adapter = new RecordingAdapter();
        adapter.configured = false;
        ImageModelGateway gateway = gateway(adapter, spec(MODEL_ID, true));
        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> gateway.generate(MODEL_ID, "prompt", 1L));
        assertEquals(503, ex.getStatus());
        assertEquals("illustration_model_unavailable", ex.getCode());
        assertTrue(ex.getMessage().contains(MODEL_ID));
        assertEquals(0, adapter.calls);
    }

    @Test
    void rejectsUnknownModelId() {
        RecordingAdapter adapter = new RecordingAdapter();
        ImageModelGateway gateway = gateway(adapter, spec(MODEL_ID, true));
        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> gateway.generate("unknown-model", "prompt", 1L));
        assertEquals(400, ex.getStatus());
        assertEquals("article_image_input", ex.getCode());
        assertEquals(0, adapter.calls);
    }

    @Test
    void propagatesAdapterFailureWithoutRetry() {
        RecordingAdapter adapter = new RecordingAdapter();
        adapter.failure = new HeronBusinessException(429, "illustration_model_rate_limit", "limited");
        ImageModelGateway gateway = gateway(adapter, spec(MODEL_ID, true));
        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> gateway.generate(MODEL_ID, "prompt", 1L));
        assertEquals("illustration_model_rate_limit", ex.getCode());
        assertEquals(1, adapter.calls);
    }
}
