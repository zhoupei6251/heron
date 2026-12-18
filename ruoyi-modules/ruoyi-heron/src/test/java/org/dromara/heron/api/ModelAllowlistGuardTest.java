package org.dromara.heron.api;

import cn.hutool.core.lang.Dict;
import com.sun.net.httpserver.HttpServer;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.dromara.heron.kernel.support.ProductionUsageService;
import org.dromara.system.api.ConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.springframework.core.env.StandardEnvironment;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 模型白名单闸：未批准的视觉模型在请求发出前就必须被拒绝，不能产生 HTTP 请求或 usage 记录。
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
@DisplayName("模型准入闸：未批准模型零请求零计费")
class ModelAllowlistGuardTest {

    private HttpServer server;
    private String baseUrl;
    private final Map<String, String> configValues = new HashMap<>();
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicInteger usageStarts = new AtomicInteger();
    private OpenAiModelClient client;
    private ProductionRunVo run;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            byte[] body = "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        configValues.put("heron.model.base-url", baseUrl);
        configValues.put("heron.model.name", "deepseek/deepseek-v4.1-flash");
        configValues.put("heron.model.api-key", "sk-test");
        configValues.put("heron.model.quality-vision-name", "deepseek/deepseek-v4-flash-vision-exp");
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private void buildClient() {
        CountingUsage usage = new CountingUsage(usageStarts);
        client = new OpenAiModelClient(new ConfigStub(configValues), new StandardEnvironment(), usage);
        run = new ProductionRunVo(1L, ProductionBizType.news_explainer, 7L, 9L, 1, "token", "{}");
    }

    @Test
    @DisplayName("未授权的视觉模型被拒绝且不发 HTTP、不记 usage")
    void unapprovedVisionModelIsRejectedBeforeRequest() {
        buildClient();
        configValues.put("heron.model.quality-vision-name", "deepseek/deepseek-v4-flash-vision-exp");
        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> client.chatWithContactSheet(run, "creative-qa.vision", client.visionReviewModel(),
                "审核分镜", "看图", new byte[]{1, 2, 3}));
        assertEquals("model_not_approved", error.getCode());
        assertEquals(0, requests.get(), "未批准模型不得发出 HTTP 请求");
        assertEquals(0, usageStarts.get(), "未批准模型不得写入 usage");
    }

    @Test
    @DisplayName("白名单内的文本模型可正常请求")
    void approvedModelReachesProvider() {
        buildClient();
        String reply = client.chat(run, "unit", "deepseek/deepseek-v4.1-flash", "契约", "需求");
        assertEquals("ok", reply);
        assertTrue(requests.get() >= 1);
        assertTrue(usageStarts.get() >= 1);
    }

    @Test
    @DisplayName("配置项只能追加白名单，空配置不放宽内置批准列表")
    void blankConfigKeepsBuiltInAllowlist() {
        configValues.put("heron.model.approved-names", " , ");
        buildClient();
        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> client.chat(run, "unit", "deepseek/deepseek-v4-flash-vision-exp", "契约", "需求"));
        assertEquals("model_not_approved", error.getCode());
        assertEquals(0, requests.get());
    }

    record ConfigStub(Map<String, String> values) implements ConfigService {

        @Override
        public String getConfigValue(String key) {
            return values.get(key);
        }

        @Override
        public Dict getConfigMap(String key) {
            return null;
        }

        @Override
        public List<Dict> getConfigArrayMap(String key) {
            return List.of();
        }

        @Override
        public <T> T getConfigObject(String key, Class<T> clazz) {
            return null;
        }

        @Override
        public <T> List<T> getConfigArray(String key, Class<T> clazz) {
            return List.of();
        }
    }

    static class CountingUsage extends ProductionUsageService {
        private final AtomicInteger starts;

        CountingUsage(AtomicInteger starts) {
            super(null);
            this.starts = starts;
        }

        @Override
        public boolean start(ProductionRunVo run, String stage, String callId, String provider, String model) {
            starts.incrementAndGet();
            return true;
        }

        @Override
        public boolean complete(ProductionRunVo run, String callId, String providerCallId,
                                Long inputTokens, Long outputTokens, long elapsedMs) {
            return true;
        }

        @Override
        public boolean fail(ProductionRunVo run, String callId, String errorCode, String providerCallId,
                            Long inputTokens, Long outputTokens, long elapsedMs) {
            return true;
        }
    }
}
