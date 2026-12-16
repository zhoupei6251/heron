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

class CloudflareWorkersAiAdapterTest {

    private static final String MODEL_ID = "cloudflare-workers-ai@flux-1-schnell";
    private static final String MODEL = "@cf/black-forest-labs/flux-1-schnell";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final class StubTransport implements CloudflareWorkersAiAdapter.Transport {
        int calls;
        String url;
        Map<String, String> headers;
        String body;
        CloudflareWorkersAiAdapter.Response response;
        IOException failure;

        @Override
        public CloudflareWorkersAiAdapter.Response send(String url, Map<String, String> headers, String body)
            throws IOException {
            calls++;
            this.url = url;
            this.headers = Map.copyOf(headers);
            this.body = body;
            if (failure != null) throw failure;
            return response;
        }
    }

    private static CloudflareWorkersAiAdapter adapter(StubTransport stub) {
        return new CloudflareWorkersAiAdapter("acct-1", "secret-token", stub);
    }

    private static ImageModelRequest request(Integer steps, Long seed) {
        return new ImageModelRequest(MODEL_ID, MODEL, "https://api.cloudflare.com/client/v4",
            "white background line art", steps, "jpeg", seed);
    }

    private static CloudflareWorkersAiAdapter.Response ok(byte[] image) {
        String base64 = Base64.getEncoder().encodeToString(image);
        return new CloudflareWorkersAiAdapter.Response(200,
            "{\"success\":true,\"errors\":[],\"result\":{\"image\":\"" + base64 + "\"}}");
    }

    private static HeronBusinessException failureFor(CloudflareWorkersAiAdapter.Response response, String expectedCode) {
        StubTransport stub = new StubTransport();
        stub.response = response;
        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> adapter(stub).generate(request(4, 42L)));
        assertEquals(expectedCode, ex.getCode());
        assertTrue(ex.getMessage().contains(MODEL_ID));
        assertFalse(ex.getMessage().contains("secret-token"));
        assertEquals(1, stub.calls);
        return ex;
    }

    @Test
    void exposesFluxSchnellCapabilities() {
        CloudflareWorkersAiAdapter adapter = adapter(new StubTransport());
        assertEquals("cloudflare-workers-ai", adapter.vendor());
        assertEquals(Set.of("jpeg"), adapter.supportedOutputFormats());
        assertEquals(8, adapter.maxSteps());
        assertFalse(adapter.supportsReferenceImage());
        assertTrue(adapter.configured());
    }

    @Test
    void unconfiguredWhenEitherCredentialBlank() {
        StubTransport stub = new StubTransport();
        for (CloudflareWorkersAiAdapter adapter : new CloudflareWorkersAiAdapter[] {
            new CloudflareWorkersAiAdapter("", "token", stub),
            new CloudflareWorkersAiAdapter("acct", "  ", stub),
            new CloudflareWorkersAiAdapter(null, "token", stub),
            new CloudflareWorkersAiAdapter("acct", null, stub)}) {
            assertFalse(adapter.configured());
            HeronBusinessException ex = assertThrows(HeronBusinessException.class, () -> adapter.generate(request(4, null)));
            assertEquals(503, ex.getStatus());
            assertEquals("illustration_model_unavailable", ex.getCode());
        }
        assertEquals(0, stub.calls);
    }

    @Test
    void sendsExpectedRequestShapeAndParsesImage() throws Exception {
        StubTransport stub = new StubTransport();
        byte[] image = {1, 2, 3, 4};
        stub.response = ok(image);
        ImageModelResult result = adapter(stub).generate(request(4, 42L));

        assertEquals(1, stub.calls);
        assertEquals("https://api.cloudflare.com/client/v4/accounts/acct-1/ai/run/@cf/black-forest-labs/flux-1-schnell",
            stub.url);
        assertEquals("Bearer secret-token", stub.headers.get("Authorization"));
        assertEquals("application/json", stub.headers.get("Content-Type"));
        JsonNode body = JSON.readTree(stub.body);
        assertEquals("white background line art", body.path("prompt").asString());
        assertEquals(4, body.path("steps").asInt());
        assertFalse(body.has("seed"));

        assertArrayEquals(image, result.image());
        assertEquals("image/jpeg", result.mediaType());
        assertEquals(MODEL_ID, result.modelId());
        assertEquals(42L, result.seed());
    }

    @Test
    void omitsStepsWhenNull() throws Exception {
        StubTransport stub = new StubTransport();
        stub.response = ok(new byte[] {9});
        ImageModelResult result = adapter(stub).generate(request(null, null));
        JsonNode body = JSON.readTree(stub.body);
        assertEquals("white background line art", body.path("prompt").asString());
        assertFalse(body.has("steps"));
        assertNull(result.seed());
    }

    @Test
    void flux2ModelsUseMultipartWithPromptAndSize() throws Exception {
        StubTransport stub = new StubTransport();
        stub.response = ok(new byte[] {7, 8});
        String model = "@cf/black-forest-labs/flux-2-klein-4b";
        adapter(stub).generate(new ImageModelRequest("cloudflare-workers-ai@flux-2-klein-4b", model,
            "https://api.cloudflare.com/client/v4", "white background line art", null, "jpeg", null));

        assertTrue(stub.headers.get("Content-Type").startsWith("multipart/form-data; boundary="));
        assertTrue(stub.body.contains("name=\"prompt\""));
        assertTrue(stub.body.contains("white background line art"));
        assertTrue(stub.body.contains("name=\"width\"\r\n\r\n1024"));
        assertTrue(stub.body.contains("name=\"height\"\r\n\r\n1024"));
        assertFalse(stub.body.contains("name=\"steps\""));
    }

    @Test
    void decodesDataUrlImage() {
        StubTransport stub = new StubTransport();
        byte[] image = {5, 6};
        String base64 = Base64.getEncoder().encodeToString(image);
        stub.response = new CloudflareWorkersAiAdapter.Response(200,
            "{\"success\":true,\"result\":{\"image\":\"data:image/jpeg;base64," + base64 + "\"}}");
        ImageModelResult result = adapter(stub).generate(request(4, null));
        assertArrayEquals(image, result.image());
        assertEquals("image/jpeg", result.mediaType());
    }

    @Test
    void authErrorsNormalizeToAuthCode() {
        for (int status : new int[] {401, 403}) {
            HeronBusinessException ex = failureFor(new CloudflareWorkersAiAdapter.Response(status,
                "{\"success\":false,\"errors\":[{\"code\":10000,\"message\":\"Authentication error\"}]}"),
                "illustration_model_auth");
            assertEquals(502, ex.getStatus());
            assertTrue(ex.getMessage().contains("Authentication error"));
        }
    }

    @Test
    void rateLimitByStatusOrMessageNormalizesToRateLimitCode() {
        HeronBusinessException byStatus = failureFor(new CloudflareWorkersAiAdapter.Response(429,
            "{\"success\":false,\"errors\":[{\"code\":971,\"message\":\"quota\"}]}"),
            "illustration_model_rate_limit");
        assertEquals(429, byStatus.getStatus());
        assertTrue(byStatus.getMessage().contains("quota"));

        HeronBusinessException byMessage = failureFor(new CloudflareWorkersAiAdapter.Response(200,
            "{\"success\":false,\"errors\":[{\"code\":3040,\"message\":\"Rate limit exceeded, try later\"}]}"),
            "illustration_model_rate_limit");
        assertEquals(429, byMessage.getStatus());
        assertTrue(byMessage.getMessage().contains("Rate limit exceeded"));
    }

    @Test
    void otherUpstreamErrorsNormalizeToUpstreamCode() {
        HeronBusinessException http500 = failureFor(new CloudflareWorkersAiAdapter.Response(500,
            "{\"success\":false,\"errors\":[{\"code\":1,\"message\":\"Internal server error\"}]}"),
            "illustration_model_upstream");
        assertEquals(502, http500.getStatus());
        assertTrue(http500.getMessage().contains("Internal server error"));

        failureFor(new CloudflareWorkersAiAdapter.Response(200, "not json"), "illustration_model_upstream");
        failureFor(new CloudflareWorkersAiAdapter.Response(200,
            "{\"success\":false,\"errors\":[{\"code\":2,\"message\":\"invalid prompt\"}]}"),
            "illustration_model_upstream");
        failureFor(new CloudflareWorkersAiAdapter.Response(200, "{\"success\":true,\"result\":{}}"),
            "illustration_model_upstream");
        failureFor(new CloudflareWorkersAiAdapter.Response(200,
            "{\"success\":true,\"result\":{\"image\":\"%%%not-base64%%%\"}}"),
            "illustration_model_upstream");
    }

    @Test
    void networkFailureNormalizesToUpstreamCode() {
        StubTransport stub = new StubTransport();
        stub.failure = new IOException("connect refused");
        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> adapter(stub).generate(request(4, null)));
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
        adapter(stub).generate(new ImageModelRequest(MODEL_ID, MODEL, "https://api.cloudflare.com/client/v4",
            prompt, null, "jpeg", null));
        assertEquals(prompt, JSON.readTree(stub.body).path("prompt").asString());
        assertTrue(stub.body.getBytes(StandardCharsets.UTF_8).length > 0);
    }

    @Test
    void rejectsBlankBaseUrl() {
        StubTransport stub = new StubTransport();
        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> adapter(stub).generate(new ImageModelRequest(MODEL_ID, MODEL, " ", "p", null, "jpeg", null)));
        assertEquals("illustration_model_upstream", ex.getCode());
        assertEquals(0, stub.calls);
    }
}
