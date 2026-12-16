package org.dromara.heron.kernel.illustration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@DisplayName("生成插画溯源字段")
class IllustrationProvenanceTest {

    @Test
    @DisplayName("溯源记录携带模型、风格卡、提示词、种子与 ISO-8601 UTC 时间")
    void carriesProvenanceFields() {
        IllustrationProvenance provenance = new IllustrationProvenance(
            "cloudflare-workers-ai@flux-1-schnell", "cloudflare-workers-ai",
            "plain-sketch", "1", "prompt text", 42L, "2026-12-15T08:30:00Z");

        assertEquals("cloudflare-workers-ai@flux-1-schnell", provenance.modelId());
        assertEquals("cloudflare-workers-ai", provenance.vendor());
        assertEquals("plain-sketch", provenance.styleCard());
        assertEquals("1", provenance.styleCardVersion());
        assertEquals("prompt text", provenance.prompt());
        assertEquals(42L, provenance.seed());
        assertEquals("2026-12-15T08:30:00Z", provenance.generatedAt());
        assertNotNull(Instant.parse(provenance.generatedAt()));
    }
}
