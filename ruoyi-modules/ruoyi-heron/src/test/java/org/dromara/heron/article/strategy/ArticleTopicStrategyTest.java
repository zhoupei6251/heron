package org.dromara.heron.article.strategy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;

class ArticleTopicStrategyTest {

    @Test
    void loadsTwelveStructuredTopics() {
        var all = ArticleTopicStrategy.all();
        assertEquals(12, all.size());
        for (var topic : all) {
            assertTrue(!topic.label().isBlank() && !topic.editorialGoal().isBlank()
                && !topic.narrative().isBlank() && !topic.evidence().isBlank()
                && !topic.applicableFormats().isEmpty() && !topic.forbidden().isEmpty(), topic.id());
        }
    }

    @Test
    void manualTopicOverridesAutomaticRouting() {
        var selected = ArticleTopicStrategy.resolve("DATA_STORY", "为什么地铁不安检", "实用指南", "news");
        assertEquals("DATA_STORY", selected.topicId());
        assertEquals("explicit", selected.topicSource());
    }

    @Test
    void autoRoutingUsesKeywordsAndSourceType() {
        assertEquals("PRACTICAL_GUIDE", ArticleTopicStrategy.autoSelect("这个设置怎么操作", null, "news"));
        assertEquals("DATA_STORY", ArticleTopicStrategy.autoSelect("任意标题", null, "dataset"));
        var auto = ArticleTopicStrategy.resolve(null, "为什么会有潮汐", null, "knowledge_pack");
        assertEquals("auto", auto.topicSource());
    }

    @Test
    void rejectsUnknownTopic() {
        var error = assertThrows(HeronBusinessException.class, () -> ArticleTopicStrategy.require("NO_SUCH_TOPIC"));
        assertEquals("article_topic_invalid", error.getCode());
    }
}
