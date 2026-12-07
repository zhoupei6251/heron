package org.dromara.heron.config.properties;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 审稿默认组合契约：作者 DeepSeek，审稿 GLM-5.3-Flash，先影子运行。 */
class ArticleQualityPropertiesTest {

    @Test
    void defaultsToCommandCodeGlmReviewerInShadowMode() {
        var properties = new ArticleQualityProperties();
        assertEquals("z-ai/glm-5.3-flash", properties.getReviewerModel());
        assertTrue(properties.shadow());
    }
}
