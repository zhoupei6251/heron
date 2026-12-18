package org.dromara.heron.article.pipeline;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Supplier;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.support.ModelJson;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.MODEL;
import lombok.extern.slf4j.Slf4j;

/**
 * 阶段内的模型调用：JSON 解析重试与单阶段请求预算统一在这里收口。
 *
 * <p>预算同时限请求数与剩余时限；JSON 重试、坏候选补试都计入同一份额度，
 * 否则一次重写在最后一轮被超时打断会被误报成模型故障。</p>
 */
@Slf4j(topic = "org.dromara.heron.article.pipeline.ArticleAutoContent")
final class ArticleModelCall {

    private record Stage(ProductionRunVo run, String nodeKey) { }

    /** 阶段内的模型调用同步执行；只在本次工作线程内绑定账本，单篇离线评测没有 Run。 */
    private static final ThreadLocal<Stage> CURRENT = new ThreadLocal<>();

    static <T> T inStage(ProductionRunVo run, String nodeKey, Supplier<T> action) {
        Stage previous = CURRENT.get();
        CURRENT.set(new Stage(run, nodeKey));
        try {
            return action.get();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    private final OpenAiModelClient llm;
    /** Run 级调用上限：所有节点共享账本，防止阶段预算叠加成不可预期的调用乘数。 */
    private final int maxRunCalls;

    ArticleModelCall(OpenAiModelClient llm) {
        this(llm, org.dromara.heron.config.properties.ArticlePipelineProperties.DEFAULT_MAX_MODEL_CALLS_PER_RUN);
    }

    ArticleModelCall(OpenAiModelClient llm, int maxRunCalls) {
        this.llm = llm;
        this.maxRunCalls = maxRunCalls;
    }

    /** 批准模型之外一律拒绝，不做静默 fallback。 */
    boolean approvedModel() {
        return MODEL.equals(llm.modelName());
    }

    static final Duration MIN_CALL_TIME = Duration.ofMinutes(2);

    static final JsonMapper JSON = JsonMapper.builder().build();

    JsonNode call(String system, String input) {
        return call(system, input, null);
    }

    /** 供应商偶发把乱码混进 JSON（实测 research.fetch 出现过），多给一次重试；预算仍由调用方统一限流。 */
    private static final int ATTEMPTS = 3;

    JsonNode call(String system, String input, ModelBudget budget) {
        Stage stage = CURRENT.get();
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            ensureRunBudget(stage);
            Duration remaining = budget == null ? null : budget.nextCall();
            String prompt = attempt == 0 ? input : input + "\n\n只输出 JSON，不要解释。";
            String answer = stage == null
                ? llm.chatWithoutUsage(system, prompt, MODEL, remaining)
                : llm.chatApproved(stage.run(), stage.nodeKey(), MODEL, system, prompt, remaining);
            if (budget != null) budget.remaining();
            if (answer == null || answer.isBlank() || answer.length() > 32000) {
                if (attempt < ATTEMPTS - 1) {
                    log.warn("图文模型返回空或超限，重试一次");
                    continue;
                }
                throw denied("article_auto_model_response", "模型返回空或超限");
            }
            try {
                return JSON.readTree(ModelJson.unwrap(answer));
            } catch (JacksonException e) {
                if (attempt < ATTEMPTS - 1) {
                    log.warn("图文模型返回不是合法 JSON，重试一次");
                    continue;
                }
                throw denied("article_auto_model_response", "模型返回内容不是合法 JSON");
            }
        }
        throw denied("article_auto_model_response", "模型返回内容不是合法 JSON");
    }

    /** 当前 Run 已消耗的模型调用数；没有活跃 Run 上下文（离线评测/单测）时按 0。 */
    long callsUsed() {
        Stage stage = CURRENT.get();
        return stage == null ? 0 : llm.callsUsed(stage.run().taskId());
    }

    /** 当前 Run 预算剩余可调用次数；未设上限时为 {@link Integer#MAX_VALUE}。 */
    int remainingRunCalls() {
        if (maxRunCalls <= 0) return Integer.MAX_VALUE;
        return (int) Math.max(0, maxRunCalls - callsUsed());
    }

    private void ensureRunBudget(Stage stage) {
        if (stage == null || maxRunCalls <= 0) return;
        long used = llm.callsUsed(stage.run().taskId());
        if (used >= maxRunCalls) {
            log.info("图文模型预算耗尽 stage={} taskId={} used={} cap={}",
                stage.nodeKey(), stage.run().taskId(), used, maxRunCalls);
            throw denied("article_auto_model_budget", "模型预算闸：Run 已达 " + maxRunCalls + " 次模型请求上限");
        }
    }

    static final class ModelBudget {
        final String stage;
        final int maxCalls;
        final long deadline;
        int calls;

        ModelBudget(String stage, int maxCalls, Duration duration) {
            this.stage = stage;
            this.maxCalls = maxCalls;
            this.deadline = System.nanoTime() + duration.toNanos();
        }

        Duration nextCall() {
            Duration left = remaining();
            if (calls >= maxCalls) throw exhausted("已达到 " + maxCalls + " 次模型请求上限");
            // 剩余时间不够一次完整重写时，按预算耗尽收口：照发请求只会被 HTTP 超时打断，
            // 失败原因就变成 model_failed，把“预算用完”误报成“模型挂了”。
            if (left.compareTo(MIN_CALL_TIME) < 0) throw exhausted("剩余时间不足一次完整调用");
            calls++;
            return left;
        }

        Duration remaining() {
            long nanos = deadline - System.nanoTime();
            if (nanos <= 0) throw exhausted("已达到阶段耗时上限");
            return Duration.ofNanos(nanos);
        }

        HeronBusinessException exhausted(String reason) {
            log.info("图文模型预算耗尽 stage={} calls={} reason={}", stage, calls, reason);
            return denied("article_auto_model_budget", "模型预算闸：" + stage + " " + reason);
        }
    }

    static HeronBusinessException denied(String code, String message) {
        return new HeronBusinessException(409, code, message);
    }

    static void dump(String name, JsonNode node) {
        String dir = System.getProperty("heron.article.debug-dir");
        if (dir == null || dir.isBlank()) return;
        try {
            var path = java.nio.file.Path.of(dir);
            java.nio.file.Files.createDirectories(path);
            java.nio.file.Files.writeString(path.resolve(name + ".json"),
                JSON.writerWithDefaultPrettyPrinter().writeValueAsString(node), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("图文中间态落盘失败 name={} reason={}", name, e.getClass().getSimpleName());
        }
    }
}

