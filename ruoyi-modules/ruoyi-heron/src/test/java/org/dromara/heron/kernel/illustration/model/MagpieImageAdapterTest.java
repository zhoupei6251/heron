package org.dromara.heron.kernel.illustration.model;

import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MagpieImageAdapterTest {

    private static final String MODEL_ID = "magpie@heron-image";
    private static final String MODEL = "group/heron-image";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final class StubTransport implements MagpieImageAdapter.Transport {
        int calls;
        String url;
        Map<String, String> headers;
        String body;
        MagpieImageAdapter.Response response;
        IOException failure;

        @Override
        public MagpieImageAdapter.Response send(String url, Map<String, String> headers, String body)
            throws IOException {
            calls++;
            this.url = url;
            this.headers = Map.copyOf(headers);
            this.body = body;
            if (failure != null) throw failure;
            return response;
        }
    }

    private static MagpieImageAdapter adapter(StubTransport stub) {
        return new MagpieImageAdapter("", "magpie", stub);
    }

    private static ImageModelRequest request(Long seed) {
        return new ImageModelRequest(MODEL_ID, MODEL, "http://127.0.0.1:3425/v1/",
            "white background line art", null, "jpeg", seed);
    }

    private static MagpieImageAdapter.Response ok(byte[] image) {
        String base64 = Base64.getEncoder().encodeToString(image);
        return new MagpieImageAdapter.Response(200,
            "{\"created\":1,\"model\":\"ai-studio/gemini-3.1-flash-lite-image\",\"data\":[{\"b64_json\":\""
                + base64 + "\",\"mime_type\":\"image/jpeg\"}]}");
    }

    private static HeronBusinessException failureFor(MagpieImageAdapter.Response response, String expectedCode) {
        StubTransport stub = new StubTransport();
        stub.response = response;
        HeronBusinessException ex = assertThrows(HeronBusinessException.class, () -> adapter(stub).generate(request(42L)));
        assertEquals(expectedCode, ex.getCode());
        assertTrue(ex.getMessage().contains(MODEL_ID));
        assertFalse(ex.getMessage().contains("magpie\""));
        assertEquals(1, stub.calls);
        return ex;
    }

    @Test
    void exposesMagpieCapabilities() {
        MagpieImageAdapter adapter = adapter(new StubTransport());
        assertEquals("magpie", adapter.vendor());
        assertEquals(Set.of("jpeg", "png"), adapter.supportedOutputFormats());
        assertEquals(8, adapter.maxSteps());
        assertFalse(adapter.supportsReferenceImage());
        assertTrue(adapter.configured());
    }

    @Test
    void unconfiguredWhenBothOverrideAndRequestBaseUrlBlank() {
        StubTransport stub = new StubTransport();
        for (String baseUrl : new String[] {"", "  ", null}) {
            MagpieImageAdapter adapter = new MagpieImageAdapter(baseUrl, "magpie", stub);
            assertTrue(adapter.configured());
            ImageModelRequest noBase = new ImageModelRequest(MODEL_ID, MODEL, baseUrl, "prompt", null, "jpeg", null);
            HeronBusinessException ex = assertThrows(HeronBusinessException.class, () -> adapter.generate(noBase));
            assertEquals(503, ex.getStatus());
            assertEquals("illustration_model_unavailable", ex.getCode());
        }
        assertEquals(0, stub.calls);
    }

    @Test
    void overrideBaseUrlTakesPrecedenceOverSpecBaseUrl() {
        StubTransport stub = new StubTransport();
        stub.response = ok(new byte[] {1});
        new MagpieImageAdapter("http://10.0.0.2:3425/v1/", "magpie", stub).generate(request(null));
        assertEquals("http://10.0.0.2:3425/v1/images/generations", stub.url);
    }

    @Test
    void sendsExpectedRequestShapeAndParsesImage() throws Exception {
        StubTransport stub = new StubTransport();
        byte[] image = {1, 2, 3, 4};
        stub.response = ok(image);
        ImageModelResult result = adapter(stub).generate(request(42L));

        assertEquals(1, stub.calls);
        assertEquals("http://127.0.0.1:3425/v1/images/generations", stub.url);
        assertEquals("Bearer magpie", stub.headers.get("Authorization"));
        assertEquals("application/json", stub.headers.get("Content-Type"));
        JsonNode body = JSON.readTree(stub.body);
        assertEquals(MODEL, body.path("model").asString());
        assertEquals("white background line art", body.path("prompt").asString());
        assertEquals(1, body.path("n").asInt());

        assertArrayEquals(image, result.image());
        assertEquals("image/jpeg", result.mediaType());
        assertEquals(MODEL_ID, result.modelId());
        assertEquals(42L, result.seed());
    }

    @Test
    void omitsAuthorizationWhenApiKeyBlank() {
        StubTransport stub = new StubTransport();
        stub.response = ok(new byte[] {9});
        new MagpieImageAdapter("http://127.0.0.1:3425/v1", " ", stub).generate(request(null));
        assertFalse(stub.headers.containsKey("Authorization"));
        assertNull(new MagpieImageAdapter("http://127.0.0.1:3425/v1", "", stub)
            .generate(request(null)).seed());
    }

    @Test
    void readsMimeTypeAndDefaultsToJpeg() {
        StubTransport stub = new StubTransport();
        byte[] image = {5, 6};
        String base64 = Base64.getEncoder().encodeToString(image);
        stub.response = new MagpieImageAdapter.Response(200,
            "{\"data\":[{\"b64_json\":\"" + base64 + "\",\"mime_type\":\"image/png\"}]}");
        ImageModelResult png = adapter(stub).generate(request(null));
        assertArrayEquals(image, png.image());
        assertEquals("image/png", png.mediaType());

        stub.response = new MagpieImageAdapter.Response(200,
            "{\"data\":[{\"b64_json\":\"" + base64 + "\"}]}");
        assertEquals("image/jpeg", adapter(stub).generate(request(null)).mediaType());
    }

    @Test
    void authErrorsNormalizeToAuthCode() {
        for (int status : new int[] {401, 403}) {
            HeronBusinessException ex = failureFor(new MagpieImageAdapter.Response(status,
                "{\"error\":{\"message\":\"bad gateway key\",\"type\":\"auth_error\"}}"),
                "illustration_model_auth");
            assertEquals(502, ex.getStatus());
            assertTrue(ex.getMessage().contains("bad gateway key"));
        }
    }

    @Test
    void rateLimitByStatusOrMessageNormalizesToRateLimitCode() {
        HeronBusinessException byStatus = failureFor(new MagpieImageAdapter.Response(429,
            "{\"error\":{\"message\":\"quota\"}}"), "illustration_model_rate_limit");
        assertEquals(429, byStatus.getStatus());
        assertTrue(byStatus.getMessage().contains("quota"));

        HeronBusinessException byMessage = failureFor(new MagpieImageAdapter.Response(502,
            "{\"error\":{\"message\":\"Rate limit exceeded, try later\"}}"), "illustration_model_rate_limit");
        assertEquals(429, byMessage.getStatus());
        assertTrue(byMessage.getMessage().contains("Rate limit exceeded"));
    }

    @Test
    void otherUpstreamErrorsNormalizeToUpstreamCode() {
        HeronBusinessException drewNothing = failureFor(new MagpieImageAdapter.Response(502,
            "{\"error\":{\"code\":null,\"message\":\"gemini-3.1-flash-lite-image drew nothing\",\"type\":\"api_error\"}}"),
            "illustration_model_upstream");
        assertEquals(502, drewNothing.getStatus());
        assertTrue(drewNothing.getMessage().contains("drew nothing"));

        failureFor(new MagpieImageAdapter.Response(404,
            "{\"error\":{\"message\":\"magpie knows no model \\\"no/such-model\\\" to draw with\"}}"),
            "illustration_model_upstream");
        failureFor(new MagpieImageAdapter.Response(200, "not json"), "illustration_model_upstream");
        failureFor(new MagpieImageAdapter.Response(200, "{\"data\":[]}"), "illustration_model_upstream");
        failureFor(new MagpieImageAdapter.Response(200,
            "{\"data\":[{\"b64_json\":\"%%%not-base64%%%\"}]}"), "illustration_model_upstream");
    }

    @Test
    void networkFailureNormalizesToUpstreamCode() {
        StubTransport stub = new StubTransport();
        stub.failure = new IOException("connect refused");
        HeronBusinessException ex = assertThrows(HeronBusinessException.class, () -> adapter(stub).generate(request(null)));
        assertEquals("illustration_model_upstream", ex.getCode());
        assertEquals(502, ex.getStatus());
        assertTrue(ex.getMessage().contains("connect refused"));
        assertEquals(1, stub.calls);
    }

    @Test
    void bodyJsonUsesUtf8Prompt() throws Exception {
        StubTransport stub = new StubTransport();
        stub.response = ok(new byte[] {1});
        String prompt = "纯白背景手绘线稿";
        adapter(stub).generate(new ImageModelRequest(MODEL_ID, MODEL, "http://127.0.0.1:3425/v1",
            prompt, null, "jpeg", null));
        assertEquals(prompt, JSON.readTree(stub.body).path("prompt").asString());
        assertTrue(stub.body.getBytes(StandardCharsets.UTF_8).length > 0);
    }
}
