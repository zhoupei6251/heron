package org.dromara.heron.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProductionBriefTest {

    @Test
    void toMap_skipsBlankQuestion() {
        assertNull(new ProductionBrief("  ", List.of(), List.of(), null).toMap());
    }

    @Test
    void toMap_carriesEvidenceAndMustExplain() {
        var map = new ProductionBrief(
            "本期讲什么？",
            List.of(new ProductionBrief.EvidenceItem("dataset/1", "ready", null)),
            List.of("同比口径一致"),
            new ProductionBrief.ExpressionHints("偏数据开场", List.of())
        ).toMap();
        assertNotNull(map);
        assertTrue(((List<?>) map.get("evidence")).size() == 1);
        assertFalse(ProductionBrief.hasPendingEvidence(map));
    }

    @Test
    void hasPendingEvidence_detectsPending() {
        var map = Map.<String, Object>of("evidence", List.of(Map.of("ref", "x", "status", "pending")));
        assertTrue(ProductionBrief.hasPendingEvidence(map));
    }

    @Test
    void hasPendingEvidence_toleratesNullAndBlank() {
        assertFalse(ProductionBrief.hasPendingEvidence(null));
        assertFalse(ProductionBrief.hasPendingEvidence(Map.of()));
        var map = new ProductionBrief("q", List.of(new ProductionBrief.EvidenceItem("r", null, null)),
            List.of(), null).toMap();
        assertFalse(ProductionBrief.hasPendingEvidence(map));
    }
}
