package org.dromara.heron.kernel.illustration.model;

import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AgnesImageAdapterTest {

    private static final String MODEL_ID = "agnes@agnes-image-2.1-flash";
    private static final String MODEL = "agnes-image-2.1-flash";
    private static final String BASE_URL = "https://apihub.agnes-ai.com/v1";

    private static final class StubTransport implements ImageModelHttp.Transport {
        int calls;
        String url;
        String body;
        ImageModelHttp.Response response;

        @Override
        public ImageModelHttp.Response send(String url, java.util.Map<String, String> headers, String body) {
            calls++;
            this.url = url;
            this.body = body;
            return response;
        }
    }

    private static final class StubDownloader implements ImageModelHttp.Downloader {
        final List<String> urls = new ArrayList<>();
        String mediaType = "";

        @Override
        public ImageModelHttp.Downloaded get(String url) {
            urls.add(url);
            return new ImageModelHttp.Downloaded(new byte[] {5}, mediaType);
        }
    }

    private static AgnesImageAdapter adapter(StubTransport transport, StubDownloader downloader) {
        return new AgnesImageAdapter("agnes-key", transport, downloader);
    }

    private static ImageModelRequest request(String size) {
        return new ImageModelRequest(MODEL_ID, MODEL, BASE_URL, "line art", size, null, null, "jpeg", null);
    }

    @Test
    void requestsUrlFormatThroughExtraBodyAndDownloadsIt() throws Exception {
        StubTransport transport = new StubTransport();
        StubDownloader downloader = new StubDownloader();
        transport.response = new ImageModelHttp.Response(200,
            "{\"data\":[{\"url\":\"https://out.example/t/0.png\",\"b64_json\":\"\"}]}");

        ImageModelResult result = adapter(transport, downloader).generate(request("1K"));

        assertEquals(BASE_URL + "/images/generations", transport.url);
        JsonNode body = ImageModelHttp.JSON.readTree(transport.body);
        assertEquals(MODEL, body.path("model").asString());
        assertEquals("1K", body.path("size").asString());
        assertEquals("1:1", body.path("ratio").asString());
        assertEquals("url", body.path("extra_body").path("response_format").asString());
        assertEquals(List.of("https://out.example/t/0.png"), downloader.urls);
        // 响应头缺媒体类型时按扩展名兜底
        assertEquals("image/png", result.mediaType());
        assertArrayEquals(new byte[] {5}, result.image());
    }

    @Test
    void blankSizeFallsBackTo1k() throws Exception {
        StubTransport transport = new StubTransport();
        transport.response = new ImageModelHttp.Response(200, "{\"data\":[{\"url\":\"https://x/a.jpg\"}]}");
        adapter(transport, new StubDownloader()).generate(request(null));
        assertEquals("1K", ImageModelHttp.JSON.readTree(transport.body).path("size").asString());
    }

    @Test
    void unconfiguredAndAuthAndRateLimitAndUpstream() {
        assertThrows(HeronBusinessException.class,
            () -> new AgnesImageAdapter("", new StubTransport(), new StubDownloader()).generate(request("1K")));

        StubTransport transport = new StubTransport();
        AgnesImageAdapter adapter = adapter(transport, new StubDownloader());

        transport.response = new ImageModelHttp.Response(401, "{\"error\":{\"message\":\"Token not provided\"}}");
        HeronBusinessException auth = assertThrows(HeronBusinessException.class,
            () -> adapter.generate(request("1K")));
        assertEquals("illustration_model_auth", auth.getCode());
        assertTrue(auth.getMessage().contains("Token not provided"));

        transport.response = new ImageModelHttp.Response(200, "{\"error\":{\"message\":\"Too many requests\"}}");
        assertEquals("illustration_model_rate_limit", assertThrows(HeronBusinessException.class,
            () -> adapter.generate(request("1K"))).getCode());

        transport.response = new ImageModelHttp.Response(200, "{\"data\":[{\"url\":\"\"}]}");
        assertEquals("illustration_model_upstream", assertThrows(HeronBusinessException.class,
            () -> adapter.generate(request("1K"))).getCode());
    }
}
