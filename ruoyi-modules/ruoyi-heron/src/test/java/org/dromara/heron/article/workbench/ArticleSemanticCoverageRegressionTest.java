package org.dromara.heron.article.workbench;

import org.dromara.heron.config.properties.ArticleQualityProperties;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.dromara.heron.article.workbench.ArticleQualityReviewServiceTest.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ArticleSemanticCoverageRegressionTest {

    @Test
    void unnumberedAssertionMustBeVisibleAndStyleAdviceDoesNotBlock() {
        var result = review("{\"pass\":true,\"issues\":[],\"suggestions\":[\"开头可以再短一点\"]}");
        assertThat(result.complete()).isTrue();
        assertThat(result.editorialPass()).isTrue();
        assertThat(result.json().path("editorialSuggestions").path(0).asString()).isEqualTo("开头可以再短一点");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"pass\":true}", "{\"pass\":true,\"issues\":[{}]}"})
    void brokenEditorialReportNeverMeansPass(String editorial) {
        var result = review(editorial);
        assertThat(result.complete()).isFalse();
        assertThat(result.failedBatches()).isEqualTo(1);
    }

    private ArticleQualityReviewService.Result review(String editorial) {
        var llm = mock(OpenAiModelClient.class);
        var policy = new ArticleQualityProperties();
        policy.setReviewerModel("reviewer");
        policy.setSemanticBatchAttempts(1);
        when(llm.modelName()).thenReturn("author");
        when(llm.chat(isNull(), anyString(), eq("reviewer"), anyString(), anyString())).thenAnswer(call -> {
            var payload = JsonMapper.builder().build().readTree((String) call.getArgument(4));
            assertThat(payload.path("body").path(1).path("text").asString()).isEqualTo("正文段落 2");
            assertThat(payload.path("sourceText").asString()).isEqualTo(snapshot().normalizedText());
            return "{\"claims\":[{\"claimId\":\"c1\",\"status\":\"SUPPORTED\"}],\"editorial\":" + editorial + "}";
        });
        return new ArticleQualityReviewService(llm, policy).review(null, document(2), ledger(1), snapshot());
    }
}
