package org.dromara.heron.article.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Run 级模型预算回归：所有节点共享 usage 计数，到达上限后不得再发请求。
 */
@DisplayName("图文 Run 模型预算：超限零请求")
class ArticleModelBudgetRegressionTest {

    private static final ProductionRunVo RUN = new ProductionRunVo(
        1L, ProductionBizType.article_line, 7L, 9L, 1, "token", "{}");

    @Test
    @DisplayName("已达 Run 调用上限时在发请求前拒绝并返回预算错误码")
    void overBudgetRejectsBeforeProviderCall() {
        OpenAiModelClient llm = mock(OpenAiModelClient.class);
        when(llm.callsUsed(anyLong())).thenReturn(12L);
        ArticleModelCall model = new ArticleModelCall(llm, 12);
        var budget = new ArticleModelCall.ModelBudget("quality.audit", 3, Duration.ofMinutes(10));

        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> ArticleModelCall.inStage(RUN, "quality.audit", () -> model.call("系统", "{}", budget)));

        assertEquals("article_auto_model_budget", error.getCode());
        verify(llm, never()).chatApproved(any(), anyString(), anyString(), anyString(), anyString(), any());
    }

    @Test
    @DisplayName("预算内调用正常映射返回 JSON，并如实读取已用次数")
    void underBudgetCallsModelOnce() {
        OpenAiModelClient llm = mock(OpenAiModelClient.class);
        when(llm.callsUsed(anyLong())).thenReturn(11L);
        when(llm.chatApproved(any(), eq("draft.compose"), eq(ArticleAutoContent.MODEL), anyString(), anyString(), any()))
            .thenReturn("{\"ok\":1}");
        ArticleModelCall model = new ArticleModelCall(llm, 12);
        var budget = new ArticleModelCall.ModelBudget("draft.compose", 3, Duration.ofMinutes(10));

        JsonNode result = ArticleModelCall.inStage(RUN, "draft.compose", () -> model.call("系统", "{}", budget));
        assertEquals(1, result.path("ok").asInt());
        assertEquals(11L, ArticleModelCall.inStage(RUN, "draft.compose", model::callsUsed).longValue());
        assertEquals(1, ArticleModelCall.inStage(RUN, "draft.compose", model::remainingRunCalls));
    }
}
