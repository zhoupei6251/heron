package org.dromara.heron.video.workbench;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GenerationEntryGatesTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    @DisplayName("数据看板线重出无 story 时拒绝")
    void dataBoardWithoutStoryRejected() {
        ObjectNode snapshot = JSON.createObjectNode();
        snapshot.put("kind", "data_board");
        snapshot.putObject("selection").put("line", "DATA_BOARD").put("dataSourceKey", "gdp");

        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> GenerationEntryGates.requireManualGenerate(snapshot, ProductionBizType.data_board, null));
        assertEquals("news_story_not_found", ex.getCode());
    }

    @Test
    @DisplayName("手工摘要让首次文稿线可提交")
    void manualSummaryAllowsFirstSubmit() {
        HeronNewsCandidate candidate = new HeronNewsCandidate();
        candidate.setEvidence(JSON.writeValueAsString(JSON.readTree("""
            {"items":[{"manual":true,"summary":"来源事实","fetchedAt":"2026-01-01T00:00:00"}],"evidenceTruncated":false}
            """)));

        assertDoesNotThrow(() -> GenerationEntryGates.requireFirstSubmit(ProductionBizType.news_explainer, candidate));
    }

    @Test
    @DisplayName("topicOnly 占位证据拒绝开拍")
    void topicOnlyEvidenceRejected() {
        HeronNewsCandidate candidate = new HeronNewsCandidate();
        candidate.setEvidence(JSON.writeValueAsString(JSON.readTree("""
            {"items":[{"title":"t","topicOnly":true,"sourceUrl":"https://example.com/x"}],"evidenceTruncated":false}
            """)));

        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> GenerationEntryGates.requireFirstSubmit(ProductionBizType.news_explainer, candidate));
        assertEquals("news_evidence_body_pending", ex.getCode());
    }
}
