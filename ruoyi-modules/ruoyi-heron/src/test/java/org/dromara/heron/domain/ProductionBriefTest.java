package org.dromara.heron.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

    @Test
    void toMap_writesFrozenAccountProfileRef() {
        var ref = new AccountProfileRef("fixture", "current", "a".repeat(64));
        var map = new ProductionBrief("讲清设置页状态", List.of(), List.of(), null, ref).toMap();

        assertNotNull(map);
        @SuppressWarnings("unchecked")
        Map<String, Object> profile = (Map<String, Object>) map.get("accountProfile");
        assertNotNull(profile);
        assertEquals("fixture", profile.get("accountId"));
        assertEquals("current", profile.get("version"));
        assertEquals("a".repeat(64), profile.get("contentHash"));
    }

    @Test
    void legacyBriefWithoutProfileKeyKeepsPendingEvidenceBehavior() {
        // 旧制作单 JSON 没有 accountProfile 键：pending 判定照旧，不依赖画像键。
        var ready = Map.<String, Object>of("evidence", List.of(Map.of("ref", "candidate:1", "status", "ready")));
        assertFalse(ProductionBrief.hasPendingEvidence(ready));
        var pending = Map.<String, Object>of("evidence", List.of(Map.of("ref", "dataset:x", "status", "pending")));
        assertTrue(ProductionBrief.hasPendingEvidence(pending));

        // 无画像引用时 toMap 不写 accountProfile 键。
        var map = new ProductionBrief("q", List.of(), List.of(), null).toMap();
        assertFalse(map.containsKey("accountProfile"));
    }

    @Test
    void profileRedLinesAreNotEvidenceOrFact() {
        var ref = new AccountProfileRef("fixture", "current", "b".repeat(64));
        var map = new ProductionBrief("讲清设置页状态", List.of(), List.of(), null, ref).toMap();

        // 红线不进证据清单，也不作为事实引用；画像节点只含身份、版本与哈希。
        assertFalse(map.containsKey("redLines"));
        @SuppressWarnings("unchecked")
        Map<String, Object> profile = (Map<String, Object>) map.get("accountProfile");
        assertNotNull(profile);
        assertEquals(3, profile.size());
        assertTrue(profile.containsKey("accountId"));
        assertTrue(profile.containsKey("version"));
        assertTrue(profile.containsKey("contentHash"));
    }
}
