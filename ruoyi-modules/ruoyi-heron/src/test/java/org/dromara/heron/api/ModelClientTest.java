package org.dromara.heron.api;

import cn.hutool.core.lang.Dict;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.illustration.model.AgnesImageAdapter;
import org.dromara.heron.kernel.illustration.model.CloudflareWorkersAiAdapter;
import org.dromara.heron.kernel.illustration.model.MagpieImageAdapter;
import org.dromara.heron.kernel.illustration.model.ModelRegistry;
import org.dromara.heron.kernel.illustration.model.ModelScopeImageAdapter;
import org.dromara.heron.kernel.illustration.model.ZhipuImageAdapter;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.dromara.heron.kernel.support.ProductionUsageService;
import org.dromara.system.api.ConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
@DisplayName("模型 client：一次 chat/completions 与失败语义")
class ModelClientTest {

    @TempDir
    private Path traceDir;
    private String previousDebugDir;
    private HttpServer server;
    private String baseUrl;
    private final Map<String, String> configValues = new HashMap<>();
    private final Map<String, Object> fallbacks = new HashMap<>();
    private final RecordingUsage usage = new RecordingUsage();
    private volatile String path;
    private volatile String authorization;
    private volatile String requestBody;
    private volatile int responseStatus = 200;
    private volatile String retryAfter;
    private final AtomicInteger requestCount = new AtomicInteger();
    private volatile String responseBody = """
        {"choices":[{"message":{"content":"ok"}}]}""";

    private OpenAiModelClient client;
    private ProductionRunVo run;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::reply);
        server.start();
        previousDebugDir = System.setProperty("heron.article.debug-dir", traceDir.toString());
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        configValues.put("heron.model.base-url", baseUrl);
        configValues.put("heron.model.name", "unit-model");
        // 单测桩模型名不在内置白名单里，通过配置项显式登记，模拟已批准模型
        configValues.put("heron.model.approved-names", "unit-model,recursive/flint-v1.1:free,review-model,other-model");
        configValues.put("heron.model.api-key", "sk-test");
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test", fallbacks));
        client = new OpenAiModelClient(new ConfigStub(configValues), environment, usage);
        run = new ProductionRunVo(1L, ProductionBizType.news_explainer, 7L, 9L, 1, "token", "{}");
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
        if (previousDebugDir == null) {
            System.clearProperty("heron.article.debug-dir");
        } else {
            System.setProperty("heron.article.debug-dir", previousDebugDir);
        }
    }

    @Test
    @DisplayName("按 OpenAI 兼容形态请求并取回内容")
    void postsChatCompletionsAndReturnsContent() {
        String content = client.chat(run, "unit", "创作契约", "写一个两页清单");

        assertEquals(1, requestCount.get());
        assertEquals("/chat/completions", path);
        assertEquals("Bearer sk-test", authorization);
        assertTrue(requestBody.contains("\"model\":\"unit-model\""), requestBody);
        assertTrue(requestBody.contains("创作契约"), requestBody);
        assertTrue(requestBody.contains("写一个两页清单"), requestBody);
        assertFalse(requestBody.contains("\"temperature\""), requestBody);
        assertFalse(requestBody.contains("reasoning_effort"), requestBody);
        assertTrue(content.startsWith("ok"), content);
    }

    @Test
    @DisplayName("未配置温度时不发送字段；配置后按阶段覆盖全局值")
    void appliesOptionalTemperatureByStage() {
        client.chat(run, "unit", "契约", "需求");
        assertFalse(requestBody.contains("\"temperature\""));

        configValues.put("heron.model.temperature", "0.4");
        client.chat(run, "unit", "契约", "需求");
        assertTrue(requestBody.contains("\"temperature\":0.4"), requestBody);

        configValues.put("heron.model.temperature.unit", "0.9");
        client.chat(run, "unit", "契约", "需求");
        assertTrue(requestBody.contains("\"temperature\":0.9"), requestBody);

        configValues.put("heron.model.temperature.unit", "9");
        client.chat(run, "unit", "契约", "需求");
        assertTrue(requestBody.contains("\"temperature\":0.4"), requestBody);
        assertEquals(4, requestCount.get());
    }

    @Test
    @DisplayName("参数表留空时环境变量兜底生效")
    void fallsBackToEnvironment() {
        configValues.remove("heron.model.base-url");
        fallbacks.put("heron.model.base-url", baseUrl);

        assertTrue(client.chat(run, "unit", "契约", "需求").startsWith("ok"));
    }

    @Test
    @DisplayName("三项配置缺一即判未配置，不发请求也不记账")
    void incompleteConfigurationFailsBeforeRequest() {
        configValues.remove("heron.model.api-key");

        HeronBusinessException error =
            assertThrows(HeronBusinessException.class, () -> client.chat(run, "unit", "契约", "需求"));

        assertEquals("model_not_configured", error.getCode());
        assertEquals(503, error.getStatus());
        assertEquals(0, requestCount.get());
        assertEquals(0, usage.starts);
    }

    @Test
    @DisplayName("HTTP 非 2xx 与空内容都是 model 类失败；生产任务的空输出重试一次")
    void httpErrorAndEmptyContentFailAsModel() {
        responseStatus = 500;
        responseBody = "boom";

        HeronBusinessException http =
            assertThrows(HeronBusinessException.class, () -> client.chat(run, "unit", "契约", "需求"));
        assertEquals("model_failed", http.getCode());
        assertEquals(1, requestCount.get());
        assertEquals("model_failed", usage.errorCode);

        responseStatus = 200;
        responseBody = "{\"choices\":[{\"message\":{\"content\":\"\"}}]}";
        HeronBusinessException empty =
            assertThrows(HeronBusinessException.class, () -> client.chat(run, "unit", "契约", "需求"));
        assertEquals("model_failed", empty.getCode());
        assertEquals(3, requestCount.get());
        assertEquals(3, usage.fails);
        assertEquals(0, usage.completes);
    }

    @Test
    @DisplayName("连接失败也只发一次请求")
    void transportFailureFailsOnceAsModel() {
        server.stop(0);

        HeronBusinessException error =
            assertThrows(HeronBusinessException.class, () -> client.chat(run, "unit", "契约", "需求"));

        assertEquals("model_failed", error.getCode());
        assertEquals(0, requestCount.get());
        assertEquals(1, usage.fails);
    }

    @Test
    @DisplayName("供应商上报的用量进账本，未上报保持空")
    void recordsReportedUsageAndKeepsUnreportedEmpty() {
        responseBody = """
            {"id":"gen-1","choices":[{"message":{"content":"ok"}}],
             "usage":{"prompt_tokens":120,"completion_tokens":340}}""";
        client.chat(run, "unit", "契约", "需求");

        assertEquals("unit", usage.stage);
        assertEquals("unit-model", usage.model);
        assertEquals("127.0.0.1", usage.provider);
        assertEquals("gen-1", usage.providerCallId);
        assertEquals(120L, usage.inputTokens);
        assertEquals(340L, usage.outputTokens);

        responseBody = "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}";
        client.chat(run, "unit", "契约", "需求");

        assertNull(usage.inputTokens);
        assertNull(usage.outputTokens);
        assertNull(usage.providerCallId);
        assertEquals(2, usage.completes);
    }

    @Test
    @DisplayName("图文模型准入在 HTTP 前验证，供应商已收费的空输出仍记入失败账本")
    void preservesUsageForEmptyArticleReply() {
        var article = new ProductionRunVo(2L, ProductionBizType.article_line, 8L, 0L, 2, "token", "{}", true);
        var rejected = assertThrows(HeronBusinessException.class, () ->
            client.chatApproved(article, "draft.compose", "other-model", "契约", "需求", null));
        assertEquals("model_not_approved", rejected.getCode());
        assertEquals(0, requestCount.get());
        assertEquals(0, usage.starts);

        responseBody = """
            {"id":"gen-empty","choices":[{"message":{"content":""}}],
             "usage":{"prompt_tokens":160,"completion_tokens":30}}""";
        var failed = assertThrows(HeronBusinessException.class, () ->
            client.chatApproved(article, "draft.compose", "unit-model", "契约", "需求", null));
        assertEquals("model_failed", failed.getCode());
        assertEquals("draft.compose", usage.stage);
        assertEquals(2, requestCount.get());
        assertEquals(2, usage.fails);
        assertEquals(0, usage.completes);
        assertEquals(160L, usage.inputTokens);
        assertEquals(30L, usage.outputTokens);
        assertEquals("gen-empty", usage.providerCallId);
    }

    @Test
    @DisplayName("单篇图文每次 HTTP 调用留痕，失败不暗中重发，也不记录密钥和错误响应体")
    void recordsArticleAttempts() throws IOException {
        configValues.put("heron.model.price-in", "0.01");
        configValues.put("heron.model.price-out", "0.03");
        responseBody = """
            {"choices":[{"message":{"content":"示例正文"}}],
             "usage":{"prompt_tokens":120,"completion_tokens":340}}""";
        client.chatWithoutUsage("契约", "需求 sk-test", "unit-model", null);
        configValues.remove("heron.model.price-out");
        client.chatWithoutUsage("契约", "需求", "unit-model", null);
        responseStatus = 503;
        responseBody = "private-error";
        assertThrows(HeronBusinessException.class, () ->
            client.chatWithoutUsage("契约", "需求", "unit-model", null));
        assertEquals(3, requestCount.get());
        try (var files = Files.list(traceDir)) {
            var calls = files.sorted().toList();
            assertEquals(3, calls.size());
            var json = JsonMapper.builder().build();
            var first = json.readTree(Files.readString(calls.getFirst()));
            assertTrue(first.path("input").toString().contains("需求"));
            assertEquals("示例正文", first.path("output").asString());
            assertEquals(120L, first.path("inputTokens").asLong());
            assertEquals(340L, first.path("outputTokens").asLong());
            assertEquals(0.0114, first.path("costCny").asDouble(), 0.00001);
            assertTrue(first.path("elapsedMs").asLong(-1) >= 0);
            assertTrue(first.path("failureReason").isNull());
            assertFalse(first.toString().contains("sk-test"));
            var second = json.readTree(Files.readString(calls.get(1)));
            assertTrue(second.path("costCny").isNull());
            assertEquals("price_unknown", second.path("costStatus").asString());
            var last = json.readTree(Files.readString(calls.getLast()));
            assertTrue(last.path("failureReason").asString().contains("503"));
            assertTrue(last.path("costCny").isNull());
            assertFalse(last.toString().contains("private-error"));
        }
    }

    @Test
    @DisplayName("同一次生产的主笔与审稿按模型区分，保留原始费用且不臆测币种")
    void distinguishesProviderCostFromConfiguredWriterPrice() throws IOException {
        var article = new ProductionRunVo(2L, ProductionBizType.article_line, 8L, 0L, 2, "token", "{}", true);
        configValues.put("heron.model.price-in", "0.01");
        configValues.put("heron.model.price-out", "0.03");
        responseBody = """
            {"choices":[{"message":{"content":"稿件"}}],
             "usage":{"prompt_tokens":160,"completion_tokens":30,"cost":0.0123456789}}""";
        client.chatApproved(article, "draft.compose", "unit-model", "契约", "需求", null);
        responseBody = """
            {"choices":[{"message":{"content":"结论"}}],
             "usage":{"prompt_tokens":260,"completion_tokens":20,"cost":"0.00025970","currency":"USD"}}""";
        client.chat(article, "article.semantic-review.batch-1", "review-model", "审稿", "正文");
        responseStatus = 502;
        responseBody = """
            {"error":"private-error","usage":{"prompt_tokens":11,"cost":"0.0001"}}""";
        assertThrows(HeronBusinessException.class, () ->
            client.chat(article, "article.semantic-review.batch-2", "review-model", "审稿", "正文"));
        assertEquals(3, requestCount.get());
        assertEquals(3, usage.starts);
        assertEquals(2, usage.completes);
        assertEquals(1, usage.fails);
        try (var files = Files.list(traceDir)) {
            var calls = files.sorted().toList();
            assertEquals(3, calls.size());
            var json = JsonMapper.builder().build();
            var writer = json.readTree(Files.readString(calls.getFirst()));
            assertEquals(0.0123456789, writer.path("providerCost").asDouble(), 1e-11);
            assertFalse(writer.has("providerCostCurrency"));
            assertEquals(0.0025, writer.path("costCny").asDouble(), 1e-8);
            var review = json.readTree(Files.readString(calls.get(1)));
            assertEquals("0.00025970", review.path("providerCost").asString());
            assertEquals("USD", review.path("providerCostCurrency").asString());
            assertEquals("review-model", review.path("model").asString());
            assertEquals("2", review.path("taskId").asString());
            assertEquals(2, review.path("attemptNo").asInt());
            assertTrue(review.path("costCny").isNull());
            assertEquals("model_price_unknown", review.path("costStatus").asString());
            var failure = json.readTree(Files.readString(calls.getLast()));
            assertEquals("0.0001", failure.path("providerCost").asString());
            assertEquals(11L, failure.path("inputTokens").asLong());
            assertFalse(failure.toString().contains("private-error"));
            assertTrue(failure.path("failureReason").asString().contains("502"));
        }
    }

    @Test
    @DisplayName("拒答、内容过滤与截断按供应商字段分类，不重试也不当成空输出")
    void classifiesRefusalContentFilterAndTruncation() {
        responseBody = """
            {"choices":[{"message":{"content":null,"refusal":"抱歉，我不能处理这类请求"},"finish_reason":"stop"}]}""";
        HeronBusinessException refused =
            assertThrows(HeronBusinessException.class, () -> client.chat(run, "unit", "契约", "需求"));
        assertEquals("model_refused", refused.getCode());
        assertTrue(refused.getMessage().contains("抱歉"), refused.getMessage());
        assertEquals("model_refused", usage.errorCode);
        assertEquals(1, requestCount.get());

        responseBody = """
            {"choices":[{"message":{"content":""},"finish_reason":"content_filter"}]}""";
        HeronBusinessException filtered =
            assertThrows(HeronBusinessException.class, () -> client.chat(run, "unit", "契约", "需求"));
        assertEquals("model_refused", filtered.getCode());
        assertEquals(2, requestCount.get());

        responseBody = """
            {"choices":[{"message":{"content":""},"finish_reason":"length"}]}""";
        HeronBusinessException truncated =
            assertThrows(HeronBusinessException.class, () -> client.chat(run, "unit", "契约", "需求"));
        assertEquals("model_output_truncated", truncated.getCode());
        assertEquals(3, requestCount.get());

        // 有内容但被截断：保持既有行为照常返回，调用记录里留 finishReason 便于定位下游解析失败。
        responseBody = """
            {"choices":[{"message":{"content":"{\\"a\\":"},"finish_reason":"length"}]}""";
        assertEquals("{\"a\":", client.chat(run, "unit", "契约", "需求"));
        assertEquals(4, requestCount.get());
    }

    @Test
    @DisplayName("429 进入同模型共享冷却：Retry-After（秒数或日期）超过等待上限时后续调用不再发请求")
    void sharesRateLimitCooldownAcrossCalls() {
        responseStatus = 429;
        responseBody = "{\"error\":\"slow down\"}";
        retryAfter = "120";

        HeronBusinessException first =
            assertThrows(HeronBusinessException.class, () -> client.chat(run, "unit", "契约", "需求"));
        assertEquals("model_rate_limited", first.getCode());
        assertEquals("model_rate_limited", usage.errorCode);
        assertEquals(1, requestCount.get());

        HeronBusinessException second =
            assertThrows(HeronBusinessException.class, () -> client.chat(run, "unit", "契约", "需求"));
        assertEquals("model_rate_limited", second.getCode());
        assertEquals(1, requestCount.get());

        retryAfter = "Fri, 01 Jan 2100 00:00:00 GMT";
        assertThrows(HeronBusinessException.class, () -> client.chat(run, "unit", "other-model", "契约", "需求"));
        HeronBusinessException other =
            assertThrows(HeronBusinessException.class, () -> client.chat(run, "unit", "other-model", "契约", "需求"));
        assertEquals("model_rate_limited", other.getCode());
        assertEquals(2, requestCount.get());
    }

    @Test
    @DisplayName("轻量选择调用优先走免费模型，未配置回落主模型，且不记账")
    void lightCallUsesFreeModelAndFallsBackToMain() {
        configValues.put("heron.model.light-name", "recursive/flint-v1.1:free");
        assertTrue(client.chatLight("契约", "需求").startsWith("ok"));
        assertTrue(requestBody.contains("\"model\":\"recursive/flint-v1.1:free\""), requestBody);

        configValues.remove("heron.model.light-name");
        client.chatLight("契约", "需求");
        assertTrue(requestBody.contains("\"model\":\"unit-model\""), requestBody);
        assertEquals(2, requestCount.get());
        assertEquals(0, usage.starts);
    }

    @Test
    @DisplayName("模型 JSON 的 reasoning.effort 优先于全局设置，未登记的模型仍走全局键")
    void reasoningEffortComesFromModelJsonFirst() {
        ModelRegistry models = new ModelRegistry(List.of(
            new CloudflareWorkersAiAdapter("acct", "token"),
            new MagpieImageAdapter("http://127.0.0.1:3425/v1", "magpie"),
            new ZhipuImageAdapter("key"),
            new AgnesImageAdapter("key"),
            new ModelScopeImageAdapter("token")));
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("test", fallbacks));
        OpenAiModelClient withModels =
            new OpenAiModelClient(new ConfigStub(configValues), environment, usage, null, models);
        configValues.put("heron.model.name", "deepseek/deepseek-v4.1-flash");
        configValues.put("heron.model.reasoning-effort", "low");

        withModels.chat(run, "unit", "契约", "需求");
        assertTrue(requestBody.contains("\"reasoning_effort\":\"max\""), requestBody);

        configValues.put("heron.model.name", "unit-model");
        withModels.chat(run, "unit", "契约", "需求");
        assertTrue(requestBody.contains("\"reasoning_effort\":\"low\""), requestBody);
        assertEquals(2, requestCount.get());
    }

    private void reply(HttpExchange exchange) throws IOException {
        requestCount.incrementAndGet();
        path = exchange.getRequestURI().getPath();
        authorization = exchange.getRequestHeaders().getFirst("Authorization");
        requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        byte[] body = responseBody.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        if (retryAfter != null) {
            exchange.getResponseHeaders().add("Retry-After", retryAfter);
        }
        exchange.sendResponseHeaders(responseStatus, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    /** 只需要 getConfigValue，其余方法在参数表读取路径上不会被调用。 */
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

    /** 只记参数，不落库；落库语义由 ProductionUsageTest 覆盖。 */
    static class RecordingUsage extends ProductionUsageService {

        private int starts;
        private int completes;
        private int fails;
        private String stage;
        private String provider;
        private String model;
        private String providerCallId;
        private String errorCode;
        private Long inputTokens;
        private Long outputTokens;

        RecordingUsage() {
            super(null);
        }

        @Override
        public boolean start(ProductionRunVo run, String stage, String callId, String provider, String model) {
            starts++;
            this.stage = stage;
            this.provider = provider;
            this.model = model;
            return true;
        }

        @Override
        public boolean complete(ProductionRunVo run, String callId, String providerCallId,
                                Long inputTokens, Long outputTokens, long elapsedMs) {
            completes++;
            this.providerCallId = providerCallId;
            this.inputTokens = inputTokens;
            this.outputTokens = outputTokens;
            return true;
        }

        @Override
        public boolean fail(ProductionRunVo run, String callId, String errorCode, String providerCallId,
                            Long inputTokens, Long outputTokens, long elapsedMs) {
            fails++;
            this.errorCode = errorCode;
            this.providerCallId = providerCallId;
            this.inputTokens = inputTokens;
            this.outputTokens = outputTokens;
            return true;
        }
    }
}
