package org.dromara.heron.kernel.illustration.model;

import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ModelScopeImageAdapterTest {

    private static final String MODEL_ID = "modelscope@qwen-image-2.1-turbo";
    private static final String MODEL = "Qwen/Qwen-Image-2.1-Turbo";
    private static final String BASE_URL = "https://api-inference.modelscope.cn/v1";

    private static final class StubTransport implements ImageModelHttp.Transport {
        final List<String> urls = new ArrayList<>();
        final List<String> bodies = new ArrayList<>();
        ImageModelHttp.Response submit;
        ImageModelHttp.Response poll;

        @Override
        public ImageModelHttp.Response send(String url, java.util.Map<String, String> headers, String body) {
            urls.add(url);
            bodies.add(body);
            return body == null ? poll : submit;
        }
    }

    private static final class StubDownloader implements ImageModelHttp.Downloader {
        final List<String> urls = new ArrayList<>();
        String mediaType = "image/png";

        @Override
        public ImageModelHttp.Downloaded get(String url) {
            urls.add(url);
            return new ImageModelHttp.Downloaded(new byte[] {3, 2, 1}, mediaType);
        }
    }

    private static ModelScopeImageAdapter adapter(StubTransport transport, StubDownloader downloader) {
        return new ModelScopeImageAdapter("ms-token", transport, downloader);
    }

    private static ImageModelRequest request() {
        return new ImageModelRequest(MODEL_ID, MODEL, BASE_URL, "line art", null, "png", 11L);
    }

    private static ImageModelHttp.Response submitted() {
        return new ImageModelHttp.Response(200, "{\"task_id\":\"t-9\",\"task_status\":\"RUNNING\"}");
    }

    private static ImageModelHttp.Response done(String url) {
        return new ImageModelHttp.Response(200,
            "{\"task_status\":\"SUCCEED\",\"output_images\":[\"" + url + "\"]}");
    }

    @Test
    void submitsPollsThenDownloadsOutput() throws Exception {
        StubTransport transport = new StubTransport();
        transport.submit = submitted();
        transport.poll = done("https://oss.example/a.png");
        StubDownloader downloader = new StubDownloader();

        ImageModelResult result = adapter(transport, downloader).generate(request());

        assertEquals(BASE_URL + "/images/generations", transport.urls.get(0));
        assertEquals(BASE_URL + "/tasks/t-9", transport.urls.get(1));
        assertNull(transport.bodies.get(1), "轮询必须是 GET");
        JsonNode body = ImageModelHttp.JSON.readTree(transport.bodies.get(0));
        assertEquals(MODEL, body.path("model").asString());
        assertEquals("line art", body.path("prompt").asString());
        assertEquals(List.of("https://oss.example/a.png"), downloader.urls);
        assertEquals("image/png", result.mediaType());
        assertEquals(11L, result.seed());
    }

    @Test
    void failedTaskCarriesUpstreamMessage() {
        StubTransport transport = new StubTransport();
        transport.submit = submitted();
        transport.poll = new ImageModelHttp.Response(200,
            "{\"task_status\":\"FAILED\",\"errors\":{\"message\":\"quota exceeded\"}}");

        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> adapter(transport, new StubDownloader()).generate(request()));
        assertEquals("illustration_model_upstream", ex.getCode());
        assertTrue(ex.getMessage().contains("quota exceeded"));
    }

    @Test
    void missingTaskIdAndMissingOutputAreRejected() {
        StubTransport transport = new StubTransport();
        transport.submit = new ImageModelHttp.Response(200, "{\"task_status\":\"SUCCEED\"}");
        assertTrue(assertThrows(HeronBusinessException.class,
            () -> adapter(transport, new StubDownloader()).generate(request())).getMessage().contains("task_id"));

        transport.submit = submitted();
        transport.poll = new ImageModelHttp.Response(200, "{\"task_status\":\"SUCCEED\",\"output_images\":[]}");
        assertTrue(assertThrows(HeronBusinessException.class,
            () -> adapter(transport, new StubDownloader()).generate(request())).getMessage().contains("output_images"));
    }

    @Test
    void unconfiguredAndAuthAndRateLimit() {
        assertThrows(HeronBusinessException.class,
            () -> new ModelScopeImageAdapter("", new StubTransport(), new StubDownloader()).generate(request()));

        StubTransport transport = new StubTransport();
        transport.submit = new ImageModelHttp.Response(401,
            "{\"errors\":{\"message\":\"Authentication failed\"}}");
        HeronBusinessException auth = assertThrows(HeronBusinessException.class,
            () -> adapter(transport, new StubDownloader()).generate(request()));
        assertEquals("illustration_model_auth", auth.getCode());
        assertTrue(auth.getMessage().contains("Authentication failed"));

        transport.submit = new ImageModelHttp.Response(429, "{\"errors\":{\"message\":\"rate limit\"}}");
        assertEquals("illustration_model_rate_limit", assertThrows(HeronBusinessException.class,
            () -> adapter(transport, new StubDownloader()).generate(request())).getCode());
    }
}
