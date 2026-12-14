package org.dromara.heron.config.properties;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 图文自动线图源链契约：主源只有一个时保持单值，兜底与主源相同时去重。 */
class ArticleAutoPropertiesTest {

    @Test
    void buildsProviderChainFromPrimaryAndFallback() {
        var properties = new ArticleAutoProperties();
        // 默认即生产/开发一致的链：Pixabay 优先，用不了再走 openverse。
        assertEquals("pixabay,openverse", properties.imageProviderChain());

        properties.setImageProvider("pixabay");
        properties.setImageProviderFallback("openverse");
        assertEquals("pixabay,openverse", properties.imageProviderChain());

        properties.setImageProviderFallback("PIXABAY");
        assertEquals("pixabay", properties.imageProviderChain());

        properties.setImageProviderFallback(" ");
        assertEquals("pixabay", properties.imageProviderChain());
    }
}
