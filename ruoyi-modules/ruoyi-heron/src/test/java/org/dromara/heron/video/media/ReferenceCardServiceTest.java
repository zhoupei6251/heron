package org.dromara.heron.video.media;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 参考卡货架改为 classpath 文件后的上架口径：只读 video/ 非草稿，草稿归档不发货。 */
class ReferenceCardServiceTest {

    @Test
    void loadsShelfCardsFromClasspathAndSkipsDrafts() {
        Map<String, ReferenceCardService.Card> shelf = new ReferenceCardService().loadShelf();

        assertEquals(199, shelf.size());
        assertTrue(shelf.containsKey("heron-kit/stage"));
        assertTrue(shelf.containsKey("video-shotcraft/camera/graze-face-tour"));
        assertTrue(shelf.containsKey("huashu-art-motion/style-recipes/10_nouveau"));
        assertTrue(shelf.containsKey("huashu-art-motion/style-recipes/_转场_迁移测试"));
        assertFalse(shelf.keySet().stream().anyMatch(id -> id.startsWith("_drafts/") || id.endsWith("README")));
        assertTrue(shelf.get("heron-kit/stage").body().contains("主体"));
        assertTrue(shelf.get("video-shotcraft/camera/graze-face-tour").body().contains("## 意图"));
    }
}
