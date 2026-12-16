package org.dromara.heron.kernel.illustration.model;

import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 图片模型调用入口：按注册表校验模型、过模型级熔断器、选厂商适配器并按模型 JSON 的退避重试策略执行。
 *
 * <p>比对单一适配器直调更稳的两道防线：</p>
 * <ul>
 *   <li><b>瞬态退避重试</b>：只对模型 JSON {@code retry.retryableCodes} 声明的错误码按指数退避重放，
 *       如 429 限流或网关偶发空出图，不重试鉴权（401/403）与参数错误；</li>
 *   <li><b>模型级熔断</b>：连续失败达 {@code circuit.failureThreshold} 后打开熔断冷却期，期间直接抛出
 *       {@code 503 illustration_model_circuit_open}，让调用链立即切到替补模型，冷却后半开放行一次探测；
 *       参数类错误不计入上游健康失败。</li>
 * </ul>
 */
@Slf4j
@Service
public class ImageModelGateway {

    private static final int DEFAULT_FAILURE_THRESHOLD = 3;
    private static final int DEFAULT_OPEN_SECONDS = 60;
    private static final long DEFAULT_INITIAL_DELAY_MS = 1_500L;
    private static final double DEFAULT_BACKOFF_MULTIPLIER = 2.0;
    private static final long DEFAULT_MAX_DELAY_MS = 15_000L;

    private final ModelRegistry registry;
    private final Clock clock;
    private final Sleeper sleeper;
    private final Map<String, CircuitState> circuits = new ConcurrentHashMap<>();

    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    @Autowired
    public ImageModelGateway(ModelRegistry registry) {
        this(registry, Clock.systemUTC(), Thread::sleep);
    }

    ImageModelGateway(ModelRegistry registry, Clock clock, Sleeper sleeper) {
        this.registry = registry;
        this.clock = clock;
        this.sleeper = sleeper;
    }

    /**
     * 按模型 id 生成一张图片。
     *
     * @param modelId 注册表模型 id
     * @param prompt  提示词
     * @param seed    溯源种子，可空
     * @return 生成结果
     * @throws HeronBusinessException 400 {@code article_image_input} 未登记模型；503 {@code illustration_model_unavailable}
     *         厂商未配置凭据；503 {@code illustration_model_circuit_open} 熔断打开；其余为适配器归一化后的上游错误
     * @throws IllegalStateException 模型未启用（或适配器意外缺失）
     */
    public ImageModelResult generate(String modelId, String prompt, Long seed) {
        IllustrationModelSpec spec = registry.require(modelId);
        if (!spec.enabled()) {
            throw new IllegalStateException("插画模型未启用：" + spec.id());
        }
        ImageModelAdapter adapter = registry.adapter(spec.vendor());
        if (adapter == null) {
            throw new IllegalStateException("插画模型 " + spec.id() + " 的厂商适配器不存在：" + spec.vendor());
        }
        if (!adapter.configured()) {
            throw new HeronBusinessException(503, "illustration_model_unavailable",
                "插画模型 " + spec.id() + " 的厂商 " + spec.vendor() + " 未配置凭据");
        }
        checkCircuitBeforeCall(spec);
        ImageModelRequest request = buildRequest(spec, prompt, seed);
        return executeWithRetryAndCircuit(spec, adapter, request);
    }

    private ImageModelRequest buildRequest(IllustrationModelSpec spec, String prompt, Long seed) {
        String outputFormat = spec.capabilities().outputFormats() == null ? null
            : spec.capabilities().outputFormats().stream().sorted().findFirst().orElse(null);
        IllustrationModelSpec.Defaults defaults = spec.defaults();
        String size = defaults == null ? null : blankToNull(defaults.size());
        String quality = defaults == null ? null : blankToNull(defaults.quality());
        Integer steps = defaults == null ? null : defaults.steps();
        return new ImageModelRequest(spec.id(), spec.model(), spec.baseUrl(),
            prompt, size, quality, steps, outputFormat, seed);
    }

    private ImageModelResult executeWithRetryAndCircuit(IllustrationModelSpec spec, ImageModelAdapter adapter,
                                                       ImageModelRequest request) {
        IllustrationModelSpec.Retry retry = spec.retry();
        int maxRetries = retry == null || retry.maxRetries() == null ? 0 : Math.max(0, retry.maxRetries());
        int attempt = 0;
        while (true) {
            try {
                ImageModelResult result = adapter.generate(request);
                recordSuccess(spec.id());
                return result;
            } catch (HeronBusinessException e) {
                boolean canRetry = attempt < maxRetries && isRetryable(retry, e.getCode());
                if (canRetry) {
                    attempt++;
                    long delayMs = delayMs(retry, attempt);
                    log.warn("插画模型瞬态失败，准备退避重试 modelId={} code={} attempt={}/{} delayMs={}",
                        spec.id(), e.getCode(), attempt, maxRetries, delayMs);
                    if (!sleep(delayMs)) {
                        recordFailure(spec, e);
                        throw new HeronBusinessException(502, "illustration_model_upstream",
                            "插画模型 " + spec.id() + " 重试等待被中断", e);
                    }
                    continue;
                }
                if (countsTowardCircuit(e.getCode())) {
                    recordFailure(spec, e);
                }
                throw e;
            } catch (RuntimeException e) {
                recordFailure(spec, e);
                throw e;
            }
        }
    }

    private void checkCircuitBeforeCall(IllustrationModelSpec spec) {
        int threshold = failureThreshold(spec);
        if (threshold <= 0) return;
        CircuitState state = circuits.get(spec.id());
        if (state == null) return;
        Instant now = clock.instant();
        synchronized (state) {
            if (state.openUntil == null) return;
            if (now.isBefore(state.openUntil)) {
                throw new HeronBusinessException(503, "illustration_model_circuit_open",
                    "插画模型 " + spec.id() + " 已熔断（连续失败 " + state.consecutiveFailures
                        + " 次，冷却至 " + state.openUntil + "）");
            }
            if (!state.halfOpenProbeInFlight) {
                state.halfOpenProbeInFlight = true;
                log.info("插画模型熔断冷却期满，放行半开探测 modelId={}", spec.id());
                return;
            }
            throw new HeronBusinessException(503, "illustration_model_circuit_open",
                "插画模型 " + spec.id() + " 半开探测中，暂拒绝并发请求");
        }
    }

    private void recordSuccess(String modelId) {
        CircuitState state = circuits.get(modelId);
        if (state == null) return;
        synchronized (state) {
            if (state.consecutiveFailures > 0 || state.openUntil != null) {
                log.info("插画模型调用恢复，关闭熔断 modelId={} priorFailures={}",
                    modelId, state.consecutiveFailures);
            }
            state.consecutiveFailures = 0;
            state.openUntil = null;
            state.halfOpenProbeInFlight = false;
        }
    }

    private void recordFailure(IllustrationModelSpec spec, Throwable failure) {
        int threshold = failureThreshold(spec);
        if (threshold <= 0) return;
        int openSeconds = openSeconds(spec);
        CircuitState state = circuits.computeIfAbsent(spec.id(), ignored -> new CircuitState());
        Instant now = clock.instant();
        synchronized (state) {
            state.consecutiveFailures++;
            state.halfOpenProbeInFlight = false;
            if (state.consecutiveFailures >= threshold) {
                state.openUntil = now.plusSeconds(openSeconds);
                log.warn("插画模型连续失败触发熔断 modelId={} consecutiveFailures={} openSeconds={} openUntil={} reason={}",
                    spec.id(), state.consecutiveFailures, openSeconds, state.openUntil, failure.getMessage());
            }
        }
    }

    private boolean sleep(long delayMs) {
        if (delayMs <= 0) {
            return !Thread.currentThread().isInterrupted();
        }
        try {
            sleeper.sleep(delayMs);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static boolean isRetryable(IllustrationModelSpec.Retry retry, String code) {
        if (retry == null || retry.retryableCodes() == null || code == null) return false;
        String target = code.strip().toLowerCase(Locale.ROOT);
        for (String item : retry.retryableCodes()) {
            if (item != null && item.strip().toLowerCase(Locale.ROOT).equals(target)) {
                return true;
            }
        }
        return false;
    }

    private static boolean countsTowardCircuit(String code) {
        return !Objects.equals("article_image_input", code)
            && !Objects.equals("illustration_model_unavailable", code)
            && !Objects.equals("illustration_model_circuit_open", code);
    }

    private static long delayMs(IllustrationModelSpec.Retry retry, int attempt) {
        long initial = retry.initialDelayMs() == null ? DEFAULT_INITIAL_DELAY_MS : retry.initialDelayMs();
        long cap = retry.maxDelayMs() == null ? DEFAULT_MAX_DELAY_MS : retry.maxDelayMs();
        double multiplier = retry.backoffMultiplier() == null ? DEFAULT_BACKOFF_MULTIPLIER : retry.backoffMultiplier();
        long computed = (long) (initial * Math.pow(multiplier, Math.max(0, attempt - 1)));
        return Math.min(Math.max(0L, computed), cap);
    }

    private static int failureThreshold(IllustrationModelSpec spec) {
        IllustrationModelSpec.Circuit circuit = spec.circuit();
        if (circuit == null || circuit.failureThreshold() == null) return DEFAULT_FAILURE_THRESHOLD;
        return circuit.failureThreshold();
    }

    private static int openSeconds(IllustrationModelSpec spec) {
        IllustrationModelSpec.Circuit circuit = spec.circuit();
        if (circuit == null || circuit.openSeconds() == null) return DEFAULT_OPEN_SECONDS;
        return circuit.openSeconds();
    }

    private static String blankToNull(String value) {
        if (value == null) return null;
        String trimmed = value.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static final class CircuitState {
        int consecutiveFailures;
        Instant openUntil;
        boolean halfOpenProbeInFlight;
    }
}
