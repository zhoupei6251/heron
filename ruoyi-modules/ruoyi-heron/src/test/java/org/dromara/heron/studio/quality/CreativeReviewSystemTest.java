package org.dromara.heron.studio.quality;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** 审片与生成侧看同一张镜头验收单：不然拍的人照一套做、审的人按另一套判。 */
class CreativeReviewSystemTest {

    @Test
    void creativeReviewCarriesTheSharedAcceptance() {
        String system = QualityReviewer.CREATIVE_REVIEW_SYSTEM;
        assertTrue(system.startsWith("# 创意审片"), "审片规则在前");
        assertTrue(system.contains("# 镜头验收单"), "应附共用验收单");
    }
}
