package org.dromara.heron.studio.quality;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 错误码 → 失败分类映射：六类各有覆盖，未知码不硬塞类别。 */
class RepairClassificationMappingTest {

    @Test
    void mapsKnownCodesToExpectedCategories() {
        assertEquals(RepairClassification.DATA, RepairClassification.fromErrorCode("data_evidence_missing"));
        assertEquals(RepairClassification.ASSET, RepairClassification.fromErrorCode("asset_reference_missing"));
        assertEquals(RepairClassification.NARRATIVE, RepairClassification.fromErrorCode("hook_promise_undelivered"));
        assertEquals(RepairClassification.NARRATIVE,
            RepairClassification.fromErrorCode("attention_promise_subject_missing"));
        assertEquals(RepairClassification.NARRATIVE,
            RepairClassification.fromErrorCode("attention_hook_text_contradiction"));
        assertEquals(RepairClassification.PROMPT, RepairClassification.fromErrorCode("prompt_contract_invalid"));
        assertEquals(RepairClassification.VISUAL, RepairClassification.fromErrorCode("visual_subtitle_overlap"));
        assertEquals(RepairClassification.VISUAL,
            RepairClassification.fromErrorCode("attention_promise_unfulfilled"));
        assertEquals(RepairClassification.VISUAL, RepairClassification.fromErrorCode("attention_cover_mismatch"));
        assertEquals(RepairClassification.MODEL, RepairClassification.fromErrorCode("model_unavailable"));
        assertEquals(RepairClassification.MODEL, RepairClassification.fromErrorCode("quality_reflect_unavailable"));
    }

    @Test
    void unknownOrBlankCode_staysUnclassified() {
        assertNull(RepairClassification.fromErrorCode("some_unrecognized_code"));
        assertNull(RepairClassification.fromErrorCode(null));
        assertNull(RepairClassification.fromErrorCode("   "));
    }
}
