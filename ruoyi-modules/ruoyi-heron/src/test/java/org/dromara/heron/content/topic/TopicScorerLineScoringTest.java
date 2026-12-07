package org.dromara.heron.content.topic;

import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.domain.HeronTopicSource;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 分产品线评分：硬门先于加权；数据/趋势/知识来源无热度、榜序观测时记 NOT_APPLICABLE，
 * 不补零、不填默认值，同时降低置信度并写明原因。
 */
class TopicScorerLineScoringTest {

    private final TopicFeatureScorer scorer = new TopicFeatureScorer();

    @Test
    void dataSourceWithoutHeatIsMarkedNotApplicableNotZero() {
        HeronTopic topic = topic("数据对比：各省价格排行与统计一览");
        HeronTopicSource source = source("DATASET", "OpenData", "FETCHED");

        var result = scorer.scoreForLine("VIDEO", topic, List.of(source), List.of());

        // 可视化词命中 + 有取证正文，视频硬门通过；没有热度观测不能被当成零热度否决。
        assertTrue(result.gatePassed(), "数据来源有可视化证据与取证正文时应通过视频硬门");
        assertTrue(result.score().doubleValue() > 0, "未适用维度被剔除后剩余维度仍应给出正分");
        ObjectNode features = result.features();
        assertEquals("NOT_APPLICABLE", features.path("HEAT_SIGNAL").path("status").asText());
        assertNull(features.path("HEAT_SIGNAL").path("normalized").asText(null));
        assertEquals("NOT_APPLICABLE", features.path("GROWTH_SIGNAL").path("status").asText());
        ObjectNode explanation = result.explanation();
        assertTrue(explanation.path("notApplicable").toString().contains("HEAT_SIGNAL"),
            "解释里必须留下不适用维度与原因");
        assertTrue(explanation.path("confidence").asDouble(1.0) < 1.0, "存在不适用维度时置信度应下调");
    }

    @Test
    void articleLineRejectsSourceWithoutFetchedBody() {
        HeronTopic topic = topic("一条没有正文的线索");
        HeronTopicSource source = source("NEWS", "Unknown", "PENDING");

        var result = scorer.scoreForLine("ARTICLE", topic, List.of(source), List.of());

        assertFalse(result.gatePassed());
        assertEquals("TOPIC_ARTICLE_NO_BODY", result.rejectCode());
    }

    @Test
    void videoLineRejectsTopicWithoutVisualEvidence() {
        HeronTopic topic = topic("一条普通的行业消息，没有可可视化的结构");
        HeronTopicSource source = source("NEWS", "Reuters", "FETCHED");

        var result = scorer.scoreForLine("VIDEO", topic, List.of(source), List.of());

        assertFalse(result.gatePassed());
        assertEquals("TOPIC_VIDEO_NO_VISUAL", result.rejectCode());
    }

    private static HeronTopic topic(String title) {
        HeronTopic topic = new HeronTopic();
        topic.setTitle(title);
        topic.setStatus("ACTIVE");
        topic.setFirstSeenAt(LocalDateTime.now(ZoneOffset.UTC).minusHours(2));
        topic.setLastSeenAt(LocalDateTime.now(ZoneOffset.UTC));
        return topic;
    }

    private static HeronTopicSource source(String sourceType, String publisher, String bodyStatus) {
        HeronTopicSource source = new HeronTopicSource();
        source.setSourceType(sourceType);
        source.setPublisher(publisher);
        source.setBodyStatus(bodyStatus);
        source.setPublishedAt(LocalDateTime.now(ZoneOffset.UTC).minusHours(2));
        return source;
    }
}
