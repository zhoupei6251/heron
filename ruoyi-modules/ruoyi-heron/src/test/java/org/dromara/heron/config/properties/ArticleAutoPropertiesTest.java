package org.dromara.heron.config.properties;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
