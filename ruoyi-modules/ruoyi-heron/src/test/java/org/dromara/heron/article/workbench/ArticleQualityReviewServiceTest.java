package org.dromara.heron.article.workbench;

import org.dromara.heron.config.properties.ArticleQualityProperties;
import org.dromara.heron.article.claim.ArticleClaim;
import org.dromara.heron.article.claim.ArticleDocument;
import org.dromara.heron.article.claim.ClaimLedger;
import org.dromara.heron.article.claim.EvidenceSnapshot;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 语义复核必须覆盖全文，不能用一次调用的上限冒充完整审核。 */
class ArticleQualityReviewServiceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void fortyClaimsUseTwoBatchesAndCoverAll() {
        var result = review(40, 20, 0);

        assertThat(result.batchCount()).isEqualTo(2);
        assertThat(result.reviewedClaims()).isEqualTo(40);
        assertThat(result.complete()).isTrue();
        assertThat(result.factPass()).isTrue();
        assertThat(result.json().path("batches").size()).isEqualTo(2);
        assertThat(result.json().path("batches").get(0).path("inputSha256").asString()).hasSize(64);
        assertThat(result.json().path("batches").get(0).path("outputSha256").asString()).hasSize(64);
    }

    @Test
    void fortyOneClaimsUseThreeBatches() {
        var result = review(41, 20, 0);

        assertThat(result.batchCount()).isEqualTo(3);
        assertThat(result.reviewedClaims()).isEqualTo(41);
        assertThat(result.complete()).isTrue();
        assertThat(result.json().path("batches").get(2).path("claimIds").size()).isEqualTo(1);
    }

    @Test
    void eightyAndHundredClaimsStillCoverEverything() {
        var eighty = review(80, 20, 0);
        var hundred = review(100, 20, 0);

        assertThat(eighty.batchCount()).isEqualTo(4);
        assertThat(eighty.reviewedClaims()).isEqualTo(80);
        assertThat(eighty.complete()).isTrue();
        assertThat(hundred.batchCount()).isEqualTo(5);
        assertThat(hundred.reviewedClaims()).isEqualTo(100);
        assertThat(hundred.complete()).isTrue();
    }

    @Test
    void omittedClaimIsRetriedAndCanOnlyPassWhenActuallyAnswered() {
        var result = review(41, 20, 1);

        assertThat(result.complete()).isTrue();
        assertThat(result.reviewedClaims()).isEqualTo(41);
        assertThat(result.factPass()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "[]",
        "[{\"claimId\":\"c1\",\"status\":\"SUPPORTED\"},{\"claimId\":\"c1\",\"status\":\"SUPPORTED\"}]",
        "[{\"claimId\":\"c1\",\"status\":\"SUPPORTED\"},{\"claimId\":\"other\",\"status\":\"SUPPORTED\"}]",
        "[{\"claimId\":\"c1\",\"status\":\"NOT_APPLICABLE\"}]"
    })
    void malformedClaimBatchNeverCountsAsReviewed(String claims) {
        var properties = new ArticleQualityProperties();
        properties.setReviewerModel("reviewer/model");
        var llm = mock(OpenAiModelClient.class);
        when(llm.modelName()).thenReturn("author/model");
        when(llm.chat(any(), anyString(), anyString(), anyString(), anyString()))
            .thenReturn("{\"claims\":" + claims + ",\"editorial\":{\"pass\":true,\"issues\":[]}}");

        var result = service(llm, properties).review(null, document(1), ledger(1), snapshot());

        assertThat(result.failedBatches()).isEqualTo(1);
        assertThat(result.reviewedClaims()).isZero();
        assertThat(result.complete()).isFalse();
        assertThat(result.factPass()).isFalse();
        assertThat(result.editorialPass()).isFalse();
        assertThat(result.json().path("batches").path(0).path("error").asString()).startsWith("reviewer_claim_");
    }

    @Test
    void editorialIssueIsNotMaskedBySupportedClaims() {
        var properties = new ArticleQualityProperties();
        properties.setReviewerModel("reviewer/model");
        var llm = mock(OpenAiModelClient.class);
        when(llm.modelName()).thenReturn("author/model");
        when(llm.chat(any(), anyString(), anyString(), anyString(), anyString())).thenReturn("""
            {"claims":[{"claimId":"c1","status":"SUPPORTED"}],
             "editorial":{"pass":true,"issues":["第 1 段缺少关键条件"]}}
            """);

        var result = service(llm, properties).review(null, document(1), ledger(1), snapshot());

        assertThat(result.factPass()).isTrue();
        assertThat(result.editorialPass()).isFalse();
        assertThat(result.editorialIssues()).containsExactly("第 1 段缺少关键条件");
    }

    @Test
    void failedBatchMarksPartialReviewAndNeverPassesFacts() {
        var properties = new ArticleQualityProperties();
        properties.setSemanticBatchSize(20);
        properties.setMaxSemanticClaims(0);
        properties.setReviewerModel("reviewer/model");
        var result = service(llm(properties, -1, 2), properties)
            .review(null, document(41), ledger(41), snapshot());

        assertThat(result.batchCount()).isEqualTo(3);
        assertThat(result.failedBatches()).isEqualTo(1);
        assertThat(result.complete()).isFalse();
        assertThat(result.factPass()).isFalse();
        assertThat(result.json().path("complete").asBoolean()).isFalse();
    }

    @Test
    void transientTimeoutIsRetriedWithinTheSameBatch() {
        var llm = mock(OpenAiModelClient.class);
        when(llm.modelName()).thenReturn("author/model");
        var calls = new AtomicInteger();
        when(llm.chat(any(), anyString(), anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            if (calls.incrementAndGet() == 2) {
                throw new RuntimeException("timeout");
            }
            return response(invocation.getArgument(4), -1);
        });

        var properties = new ArticleQualityProperties();
        properties.setSemanticBatchSize(20);
        properties.setReviewerModel("reviewer/model");
        var result = service(llm, properties).review(null, document(41), ledger(41), snapshot());
        assertThat(result.batchCount()).isEqualTo(3);
        assertThat(result.failedBatches()).isZero();
        assertThat(result.complete()).isTrue();
        assertThat(calls.get()).isEqualTo(4);
    }

    @Test
    void hardLimitIsExplicitTruncationNotSilentPass() {
        var properties = new ArticleQualityProperties();
        properties.setSemanticBatchSize(20);
        properties.setMaxSemanticClaims(40);
        properties.setReviewerModel("reviewer/model");
        var result = service(llm(properties, -1, -1), properties).review(null, document(41), ledger(41), snapshot());

        assertThat(result.truncated()).isTrue();
        assertThat(result.reviewedClaims()).isEqualTo(40);
        assertThat(result.complete()).isFalse();
        assertThat(result.factPass()).isFalse();
        assertThat(result.json().path("coverage").path("truncated").asBoolean()).isTrue();
    }

    @Test
    void longClaimBlockIsSentWithoutTruncation() {
        var properties = new ArticleQualityProperties();
        properties.setSemanticBatchSize(20);
        properties.setMaxSemanticClaims(0);
        properties.setReviewerModel("reviewer/model");
        var prompt = new AtomicReference<String>();
        var llm = mock(OpenAiModelClient.class);
        when(llm.modelName()).thenReturn("author/model");
        when(llm.chat(any(), anyString(), anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            prompt.set(invocation.getArgument(4));
            return response(invocation.getArgument(4), -1);
        });
        String text = "甲".repeat(1500) + "关键句在末尾";
        var document = new ArticleDocument(ArticleDocument.SCHEMA, "长段落测试",
            List.of(new ArticleDocument.ArticleBlock("p1", "LEAD", text, List.of(), null)), List.of(), List.of());

        var result = service(llm, properties).review(null, document, ledger(1), snapshot());

        assertThat(result.complete()).isTrue();
        assertThat(prompt.get()).contains("关键句在末尾");
    }

    @Test
    @DisplayName("增量复核只送审改动过的主张，其余按稳定哈希复用上一版结论")
    void incrementalReviewReusesUnchangedClaimsAndOnlySendsChanged() {
        var properties = properties();
        var first = service(mockLlm(new AtomicReference<>(), new AtomicInteger()), properties)
            .review(null, document(3), ledger(3), snapshot());
        assertThat(first.complete()).isTrue();

        List<ArticleClaim> changed = List.of(
            claim("d1", "事实 1"), claim("d2", "全新主张 2"), claim("d3", "事实 3"));
        ClaimLedger secondLedger = new ClaimLedger(ClaimLedger.SCHEMA, changed, List.of(), 3, 0, 3, 3);
        var prompt = new AtomicReference<String>();
        var calls = new AtomicInteger();
        var second = service(mockLlm(prompt, calls), properties)
            .review(null, document(3), secondLedger, snapshot(), first.json());

        assertThat(second.complete()).isTrue();
        assertThat(second.reviewedClaims()).isEqualTo(3);
        assertThat(second.batchCount()).isEqualTo(1);
        assertThat(second.json().path("reusedClaims").asInt()).isEqualTo(2);
        assertThat(second.factPass()).isTrue();
        assertThat(calls.get()).isEqualTo(1);
        JsonNode payload = JSON.readTree(prompt.get());
        assertThat(payload.path("claims").size()).isEqualTo(1);
        assertThat(payload.path("claims").get(0).path("claimId").asString()).isEqualTo("d2");
    }

    @Test
    @DisplayName("主张、来源与编辑结论全未变化时零模型调用直接复用")
    void fullyUnchangedReviewReusesWithoutModelCall() {
        var properties = properties();
        var first = service(mockLlm(new AtomicReference<>(), new AtomicInteger()), properties)
            .review(null, document(3), ledger(3), snapshot());
        var llm = mock(OpenAiModelClient.class);
        when(llm.modelName()).thenReturn("author/model");

        var second = service(llm, properties).review(null, document(3), ledger(3), snapshot(), first.json());

        assertThat(second.complete()).isTrue();
        assertThat(second.reviewedClaims()).isEqualTo(3);
        assertThat(second.batchCount()).isZero();
        assertThat(second.json().path("reusedClaims").asInt()).isEqualTo(3);
        assertThat(second.factPass()).isTrue();
        verify(llm, never()).chat(any(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("模型或提示词版本变化时不复用旧结论，退回全量复核")
    void priorWithDifferentModelIsNeverReused() {
        var first = service(mockLlm(new AtomicReference<>(), new AtomicInteger()), properties())
            .review(null, document(3), ledger(3), snapshot());
        var properties = properties();
        properties.setReviewerModel("reviewer/other");
        var prompt = new AtomicReference<String>();
        var calls = new AtomicInteger();
        var second = service(mockLlm(prompt, calls), properties)
            .review(null, document(3), ledger(3), snapshot(), first.json());

        assertThat(second.complete()).isTrue();
        assertThat(second.json().path("reusedClaims").asInt()).isZero();
        assertThat(calls.get()).isEqualTo(1);
        assertThat(JSON.readTree(prompt.get()).path("claims").size()).isEqualTo(3);
    }

    private static ArticleQualityProperties properties() {
        var properties = new ArticleQualityProperties();
        properties.setSemanticBatchSize(20);
        properties.setMaxSemanticClaims(0);
        properties.setReviewerModel("reviewer/model");
        return properties;
    }

    private static OpenAiModelClient mockLlm(AtomicReference<String> prompt, AtomicInteger calls) {
        var llm = mock(OpenAiModelClient.class);
        when(llm.modelName()).thenReturn("author/model");
        when(llm.chat(any(), anyString(), anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            calls.incrementAndGet();
            prompt.set(invocation.getArgument(4));
            return response(invocation.getArgument(4), -1);
        });
        return llm;
    }

    private static ArticleClaim claim(String id, String text) {
        return ArticleClaim.supported(id, "p" + id.substring(1), ArticleClaim.TYPE_NUMBER, text,
            ArticleClaim.SEVERITY_NORMAL,
            List.of(new ArticleClaim.ClaimEvidence("s1", 0, 2, "事实", "SUPPORTS")));
    }

    private ArticleQualityReviewService.Result review(int claims, int batchSize, int omitIndexInBatch) {
        var properties = new ArticleQualityProperties();
        properties.setSemanticBatchSize(batchSize);
        properties.setMaxSemanticClaims(0);
        properties.setReviewerModel("reviewer/model");
        return service(llm(properties, omitIndexInBatch, -1), properties)
            .review(null, document(claims), ledger(claims), snapshot());
    }

    private OpenAiModelClient llm(ArticleQualityProperties properties, int omitIndexInBatch, int failBatch) {
        var llm = mock(OpenAiModelClient.class);
        when(llm.modelName()).thenReturn("author/model");
        AtomicInteger batch = new AtomicInteger();
        when(llm.chat(any(), anyString(), anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            int current = batch.incrementAndGet();
            if (failBatch > 0 && current >= failBatch && current <= failBatch + 1) {
                throw new RuntimeException("reviewer timeout");
            }
            int omit = omitIndexInBatch > 0 && current == 2 ? omitIndexInBatch - 1 : -1;
            return response(invocation.getArgument(4), omit);
        });
        return llm;
    }

    private static String response(String prompt, int omitIndex) {
        JsonNode payload = JSON.readTree(prompt);
        ObjectNode root = JSON.createObjectNode();
        var claims = root.putArray("claims");
        int index = 0;
        for (JsonNode claim : payload.path("claims")) {
            if (index++ == omitIndex) continue;
            claims.addObject().put("claimId", claim.path("claimId").asString())
                .put("status", "SUPPORTED").put("reason", "证据方向一致");
        }
        root.putObject("editorial").put("pass", true).putArray("issues");
        return root.toString();
    }

    private ArticleQualityReviewService service(OpenAiModelClient llm, ArticleQualityProperties properties) {
        return new ArticleQualityReviewService(llm, properties);
    }

    static ArticleDocument document(int count) {
        List<ArticleDocument.ArticleBlock> blocks = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            blocks.add(new ArticleDocument.ArticleBlock("p" + (index + 1), index == 0 ? "LEAD" : "PARAGRAPH",
                "正文段落 " + (index + 1), List.of(), null));
        }
        return new ArticleDocument(ArticleDocument.SCHEMA, "测试文章", blocks, List.of(), List.of());
    }

    static ClaimLedger ledger(int count) {
        List<ArticleClaim> claims = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            claims.add(ArticleClaim.supported("c" + (index + 1), "p" + (index + 1), ArticleClaim.TYPE_NUMBER,
                "事实 " + (index + 1), ArticleClaim.SEVERITY_NORMAL,
                List.of(new ArticleClaim.ClaimEvidence("s1", 0, 2, "事实", "SUPPORTS"))));
        }
        return new ClaimLedger(ClaimLedger.SCHEMA, claims, List.of(), count, 0, count, count);
    }

    static EvidenceSnapshot snapshot() {
        return new EvidenceSnapshot(EvidenceSnapshot.SCHEMA, "snap", "https://example.test/a", "a".repeat(64),
            "事实 1 事实 2", List.of(new EvidenceSnapshot.EvidenceSegment("s1", 0, 0, 7, "事实 1 事实 2", "b".repeat(64))));
    }
}
