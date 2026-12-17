package org.dromara.heron.article.strategy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.DisplayName;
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
        assertEquals(1.0, selected.confidence());
        assertTrue(selected.reason().contains("DATA_STORY"));
    }

    @Test
    @DisplayName("全部已登记题材都可显式选择且 AI 可读的适用格式均存在")
    void everyRegisteredTopicRoutesExplicitlyWithKnownFormats() {
        for (ArticleTopicStrategy strategy : ArticleTopicStrategy.all()) {
            var selected = ArticleTopicStrategy.resolve(strategy.id(), "任意标题", null, "news");
            assertEquals(strategy.id(), selected.topicId());
            assertEquals("explicit", selected.topicSource());
            for (String format : strategy.applicableFormats()) {
                assertTrue(org.dromara.heron.article.quality.ArticleFormatProfile.isKnown(format),
                    strategy.id() + " 引用了未登记的格式 " + format);
            }
        }
    }

    @Test
    void autoRoutingUsesKeywordsAndSourceType() {
        assertEquals("PRACTICAL_GUIDE", ArticleTopicStrategy.autoSelect("这个设置怎么操作", null, "news"));
        assertEquals("DATA_STORY", ArticleTopicStrategy.autoSelect("任意标题", null, "dataset"));
        var auto = ArticleTopicStrategy.resolve(null, "为什么会有潮汐", null, "knowledge_pack");
        assertEquals("auto", auto.topicSource());
    }

    @Test
    @DisplayName("无关键词命中按来源回退，不再把所有新闻都分到 HOT_NEWS")
    void weakMatchFallsBackBySourceWithLowConfidenceAndReason() {
        var news = ArticleTopicStrategy.resolve(null, "一条没有题材关键词的新闻标题", null, "news");
        assertEquals("EXPLAINER", news.topicId());
        assertTrue(news.confidence() <= 0.4);
        assertTrue(news.reason().contains("无关键词命中"));
        assertNotEquals("HOT_NEWS", news.topicId());

        var knowledge = ArticleTopicStrategy.resolve(null, "任意标题", null, "knowledge_pack");
        assertEquals("KNOWLEDGE", knowledge.topicId());
        assertTrue(knowledge.reason().contains("knowledge_pack"));

        var trend = ArticleTopicStrategy.resolve(null, "任意标题", null, "trend");
        assertEquals("DATA_STORY", trend.topicId());
    }

    @Test
    @DisplayName("同分优先来源吻合，其次命中数，最后定义顺序；置信度与理由都落盘")
    void tiesAreBrokenDeterministicallyAndExplained() {
        // "为什么" 同时命中 KNOWLEDGE 与 EXPLAINER；knowledge_pack 来源加分只给 KNOWLEDGE。
        var tied = ArticleTopicStrategy.classify("为什么会有潮汐", null, "knowledge_pack");
        assertEquals("KNOWLEDGE", tied.topicId());
        assertTrue(tied.reason().contains("来源类型加分"));
        assertTrue(tied.confidence() >= 0.5 && tied.confidence() <= 0.95);

        var noSource = ArticleTopicStrategy.classify("为什么会有潮汐", null, "rss");
        assertEquals("KNOWLEDGE", noSource.topicId());
        assertTrue(noSource.reason().contains("同分"));
        assertTrue(noSource.confidence() < tied.confidence());
    }

    @Test
    @DisplayName("题材推荐格式与格式档案绑定：人工题材优先于独立格式选择")
    void preferredFormatFollowsTopicStrategy() {
        assertEquals("data-story", ArticleTopicStrategy.preferredFormat("DATA_STORY", "standard"));
        assertEquals("practical-guide", ArticleTopicStrategy.preferredFormat("PRACTICAL_GUIDE", "standard"));
        assertEquals("knowledge", ArticleTopicStrategy.preferredFormat("KNOWLEDGE", "standard"));
        assertEquals("deep-explainer", ArticleTopicStrategy.preferredFormat("HISTORY_STORY", "standard"));
        // 未知题材不抛错，退回调用方给的兜底格式。
        assertEquals("standard", ArticleTopicStrategy.preferredFormat("NO_SUCH", "standard"));
    }

    @Test
    void rejectsUnknownTopic() {
        var error = assertThrows(HeronBusinessException.class, () -> ArticleTopicStrategy.require("NO_SUCH_TOPIC"));
        assertEquals("article_topic_invalid", error.getCode());
    }
}
