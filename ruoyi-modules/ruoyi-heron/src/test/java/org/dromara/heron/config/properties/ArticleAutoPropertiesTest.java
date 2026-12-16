package org.dromara.heron.config.properties;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 图文自动线图源链契约：通用链与知识链分开配置，留空时互相兜底，避免整条链消失。 */
class ArticleAutoPropertiesTest {

    @Test
    void buildsGeneralAndKnowledgeChains() {
        var properties = new ArticleAutoProperties();
        // 默认即生产/开发一致的链：通用链 Pixabay 优先，知识链 Commons 优先。
        assertEquals("pixabay,commons,openverse", properties.imageProviderChain());
        assertEquals("commons,openverse,pixabay", properties.imageProviderKnowledgeChain());

        properties.setImageProviders("pixabay,commons,openverse");
        properties.setImageProvidersKnowledge("commons,openverse");
        assertEquals("pixabay,commons,openverse", properties.imageProviderChain());
        assertEquals("commons,openverse", properties.imageProviderKnowledgeChain());

        properties.setImageProviders(" ");
        assertEquals("commons,openverse", properties.imageProviderChain());

        properties.setImageProviders("pixabay");
        properties.setImageProvidersKnowledge(" ");
        assertEquals("pixabay", properties.imageProviderKnowledgeChain());
    }

    @Test
    void illustrationDefaultsAllowStartupWithoutCredentials() {
        var properties = new ArticleAutoProperties();
        assertTrue(properties.isIllustrationEnabled());
        assertEquals("plain-sketch", properties.getIllustrationStyleCard());
        assertEquals("modelscope@qwen-image-2.1-turbo,agnes@agnes-image-2.1-flash,"
            + "cloudflare-workers-ai@flux-2-klein-4b,magpie@heron-image,zhipu@cogview-3-flash",
            properties.getIllustrationModels());
        assertEquals("default", properties.getIllustrationModelFamily());
        assertEquals(2, properties.getIllustrationCandidates());
        assertEquals(1, properties.getIllustrationRetries());
        assertEquals(10000.0, properties.getIllustrationDailyNeurons());
    }
}
