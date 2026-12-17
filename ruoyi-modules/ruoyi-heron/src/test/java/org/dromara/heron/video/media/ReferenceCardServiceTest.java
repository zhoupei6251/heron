package org.dromara.heron.video.media;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 参考卡货架改为 classpath 文件后的上架口径：只读弹药桶货架，说明文件不发货。 */
class ReferenceCardServiceTest {

    @Test
    void loadsShelfCardsFromClasspath() {
        Map<String, ReferenceCardService.Card> shelf = new ReferenceCardService().loadShelf();

        assertEquals(198, shelf.size());
        assertTrue(shelf.containsKey("heron-kit/stage"));
        assertTrue(shelf.containsKey("video-shotcraft/camera/graze-face-tour"));
        assertTrue(shelf.containsKey("huashu-art-motion/style-recipes/10_nouveau"));
        assertFalse(shelf.keySet().stream().anyMatch(id -> id.startsWith("_drafts/") || id.endsWith("README")));
        assertTrue(shelf.get("heron-kit/stage").body().contains("主体"));
        assertTrue(shelf.get("video-shotcraft/camera/graze-face-tour").body().contains("## 意图"));
    }

    @Test
    void decodesChineseIdsFromCustomFixturePattern() {
        ReferenceCardService service = new ReferenceCardService(
            "classpath*:reference-card-fixtures/ammo/video/reference-cards/**/*.md");
        Map<String, ReferenceCardService.Card> shelf = service.loadShelf();

        assertEquals(1, shelf.size());
        assertTrue(shelf.containsKey("中文/样例卡"));
        assertEquals("中文样例卡", shelf.get("中文/样例卡").title());
        assertTrue(shelf.get("中文/样例卡").body().contains("URL 解码"));
    }
}
