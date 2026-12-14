package org.dromara.heron.article.pipeline;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.dromara.heron.domain.HeronBusinessException;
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

    private final OpenAiModelClient llm;

    ArticleModelCall(OpenAiModelClient llm) {
        this.llm = llm;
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

    JsonNode call(String system, String input, ModelBudget budget) {
        for (int attempt = 0; attempt < 2; attempt++) {
            Duration remaining = budget == null ? null : budget.nextCall();
            String answer = llm.chatWithoutUsage(system, attempt == 0 ? input : input + "\n\n只输出 JSON，不要解释。", MODEL, remaining);
            if (budget != null) budget.remaining();
            if (answer == null || answer.isBlank() || answer.length() > 32000) {
                if (attempt == 0) {
                    log.warn("图文模型返回空或超限，重试一次");
                    continue;
                }
                throw denied("article_auto_model_response", "模型返回空或超限");
            }
            try {
                return JSON.readTree(ModelJson.unwrap(answer));
            } catch (JacksonException e) {
                if (attempt == 0) {
                    log.warn("图文模型返回不是合法 JSON，重试一次");
                    continue;
                }
                throw denied("article_auto_model_response", "模型返回内容不是合法 JSON");
            }
        }
        throw denied("article_auto_model_response", "模型返回内容不是合法 JSON");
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

