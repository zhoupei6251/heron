package org.dromara.heron.kernel.illustration.model;

import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ZhipuImageAdapterTest {

    private static final String MODEL_ID = "zhipu@cogview-3-flash";
    private static final String MODEL = "cogview-3-flash";
    private static final String BASE_URL = "https://open.bigmodel.cn/api/paas/v4";

    private static final class StubTransport implements ImageModelHttp.Transport {
        int calls;
        String url;
        String body;
        ImageModelHttp.Response response;
        IOException failure;

        @Override
        public ImageModelHttp.Response send(String url, java.util.Map<String, String> headers, String body)
            throws IOException {
            calls++;
            this.url = url;
            this.body = body;
            if (failure != null) throw failure;
            return response;
        }
    }

    private static final class StubDownloader implements ImageModelHttp.Downloader {
        final List<String> urls = new ArrayList<>();
        byte[] bytes = {1, 2, 3};
        String mediaType = "image/png";

        @Override
        public ImageModelHttp.Downloaded get(String url) {
            urls.add(url);
            return new ImageModelHttp.Downloaded(bytes, mediaType);
        }
    }

    private static ZhipuImageAdapter adapter(StubTransport transport, StubDownloader downloader) {
        return new ZhipuImageAdapter("zhipu-key", transport, downloader);
    }

    private static ImageModelHttp.Response urlOk(String url) {
        return new ImageModelHttp.Response(200, "{\"data\":[{\"url\":\"" + url + "\"}]}");
    }

    private static ImageModelRequest request(String size) {
        return new ImageModelRequest(MODEL_ID, MODEL, BASE_URL, "white background line art", size, null, null,
            "jpeg", 7L);
    }

    @Test
    void exposesVendorCapabilities() {
        ZhipuImageAdapter adapter = adapter(new StubTransport(), new StubDownloader());
        assertEquals("zhipu", adapter.vendor());
        assertEquals(java.util.Set.of("jpeg", "png"), adapter.supportedOutputFormats());
        assertTrue(adapter.configured());
        assertFalse(adapter(new StubTransport(), new StubDownloader()).supportsReferenceImage());
    }

    @Test
    void unconfiguredWhenKeyBlank() {
        StubTransport transport = new StubTransport();
        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> new ZhipuImageAdapter("  ", transport, new StubDownloader()).generate(request("1024x1024")));
        assertEquals(503, ex.getStatus());
        assertEquals("illustration_model_unavailable", ex.getCode());
        assertEquals(0, transport.calls);
    }

    @Test
    void sendsPromptThenDownloadsReturnedUrl() throws Exception {
        StubTransport transport = new StubTransport();
        StubDownloader downloader = new StubDownloader();
        downloader.bytes = new byte[] {9, 8, 7};
        downloader.mediaType = "image/jpeg";
        transport.response = urlOk("https://maas.example/w.png");

        ImageModelResult result = adapter(transport, downloader).generate(request("1024x1024"));

        assertEquals(BASE_URL + "/images/generations", transport.url);
        JsonNode body = ImageModelHttp.JSON.readTree(transport.body);
        assertEquals(MODEL, body.path("model").asString());
        assertEquals("white background line art", body.path("prompt").asString());
        assertEquals("1024x1024", body.path("size").asString());
        assertEquals(List.of("https://maas.example/w.png"), downloader.urls);
        assertArrayEquals(new byte[] {9, 8, 7}, result.image());
        assertEquals("image/jpeg", result.mediaType());
        assertEquals(MODEL_ID, result.modelId());
        assertEquals(7L, result.seed());
    }

    @Test
    void omitsSizeWhenBlank() throws Exception {
        StubTransport transport = new StubTransport();
        transport.response = urlOk("https://maas.example/w.png");
        adapter(transport, new StubDownloader()).generate(request(" "));
        assertFalse(ImageModelHttp.JSON.readTree(transport.body).has("size"));
    }

    @Test
    void normalizesAuthRateLimitAndUpstreamErrors() {
        StubTransport transport = new StubTransport();
        ZhipuImageAdapter adapter = adapter(transport, new StubDownloader());

        transport.response = new ImageModelHttp.Response(401, "{\"error\":{\"message\":\"bad key\"}}");
        HeronBusinessException auth = assertThrows(HeronBusinessException.class,
            () -> adapter.generate(request("1024x1024")));
        assertEquals(502, auth.getStatus());
        assertEquals("illustration_model_auth", auth.getCode());
        assertTrue(auth.getMessage().contains("bad key"));

        transport.response = new ImageModelHttp.Response(429, "{\"error\":{\"message\":\"quota\"}}");
        HeronBusinessException limited = assertThrows(HeronBusinessException.class,
            () -> adapter.generate(request("1024x1024")));
        assertEquals(429, limited.getStatus());
        assertEquals("illustration_model_rate_limit", limited.getCode());

        transport.response = new ImageModelHttp.Response(500, "{\"error\":{\"message\":\"boom\"}}");
        assertEquals("illustration_model_upstream", assertThrows(HeronBusinessException.class,
            () -> adapter.generate(request("1024x1024"))).getCode());

        transport.response = new ImageModelHttp.Response(200, "{\"data\":[]}");
        assertTrue(assertThrows(HeronBusinessException.class, () -> adapter.generate(request("1024x1024")))
            .getMessage().contains("data[0].url"));

        transport.response = new ImageModelHttp.Response(200, "not json");
        assertEquals("illustration_model_upstream", assertThrows(HeronBusinessException.class,
            () -> adapter.generate(request("1024x1024"))).getCode());
    }

    @Test
    void networkFailureAndEmptyDownloadNormalizeToUpstream() {
        StubTransport transport = new StubTransport();
        transport.failure = new IOException("connect refused");
        HeronBusinessException network = assertThrows(HeronBusinessException.class,
            () -> adapter(transport, new StubDownloader()).generate(request("1024x1024")));
        assertEquals("illustration_model_upstream", network.getCode());
        assertEquals(502, network.getStatus());
        assertTrue(network.getMessage().contains("connect refused"));

        StubTransport ok = new StubTransport();
        ok.response = urlOk("https://maas.example/w.png");
        StubDownloader empty = new StubDownloader();
        empty.bytes = new byte[0];
        assertTrue(assertThrows(HeronBusinessException.class,
            () -> adapter(ok, empty).generate(request("1024x1024"))).getMessage().contains("图片下载为空"));
    }

    @Test
    void mediaTypeFallsBackToUrlExtension() {
        assertEquals("image/png", ImageModelHttp.mediaType("", "https://x/a.png"));
        assertEquals("image/jpeg", ImageModelHttp.mediaType(null, "https://x/a.jpg"));
        assertEquals("image/png", ImageModelHttp.mediaType("IMAGE/PNG", "https://x/a.jpg"));
    }
}
