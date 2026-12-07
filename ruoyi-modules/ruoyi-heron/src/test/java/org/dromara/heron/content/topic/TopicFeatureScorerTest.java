package org.dromara.heron.content.topic;

import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.domain.HeronTopicSignal;
import org.dromara.heron.domain.HeronTopicSource;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 选题评分：风险先否决，同分才看视觉潜力。 */
class TopicFeatureScorerTest {

    private final TopicFeatureScorer scorer = new TopicFeatureScorer();

    @Test
    void highRiskSignalHoldsEvenWithStrongEvidence() {
        HeronTopic topic = topic("海外数据中心扩张");
        HeronTopicSource source = source("Reuters", 1, "FETCHED");
        HeronTopicSignal risk = signal("RISK", new BigDecimal("0.80"));

        var result = scorer.score(topic, List.of(source), List.of(risk));

        assertEquals("HOLD", result.decision());
        assertEquals("TOPIC_RISK_REVIEW", result.rejectCode());
    }

    @Test
    void visualTitleWithEnoughEvidenceBecomesVideo() {
        HeronTopic topic = topic("数据对比：三条价格曲线背后的真实变化");
        HeronTopicSource source = source("Reuters", 1, "FETCHED");
        HeronTopicSignal heat = signal("HEAT", new BigDecimal("0.90"));
        HeronTopicSignal growth = signal("GROWTH", new BigDecimal("0.90"));

        var result = scorer.score(topic, List.of(source), List.of(heat, growth));

        assertEquals("VIDEO", result.decision());
        assertTrue(result.score().doubleValue() >= 0.52);
    }

    @Test
    void fetchedSourceIsRequiredForArticle() {
        HeronTopic topic = topic("一条没有正文的线索");
        HeronTopicSource source = source("Unknown", 1, "PENDING");

        var result = scorer.score(topic, List.of(source), List.of());

        assertEquals("HOLD", result.decision());
        assertEquals("TOPIC_EVIDENCE_GAP", result.rejectCode());
    }

    private static HeronTopic topic(String title) {
        HeronTopic topic = new HeronTopic();
        topic.setTitle(title);
        topic.setStatus("ACTIVE");
        topic.setFirstSeenAt(LocalDateTime.now(ZoneOffset.UTC).minusHours(2));
        topic.setLastSeenAt(LocalDateTime.now(ZoneOffset.UTC));
        return topic;
    }

    private static HeronTopicSource source(String publisher, int rank, String bodyStatus) {
        HeronTopicSource source = new HeronTopicSource();
        source.setPublisher(publisher);
        source.setRankNo(rank);
        source.setBodyStatus(bodyStatus);
        source.setPublishedAt(LocalDateTime.now(ZoneOffset.UTC).minusHours(2));
        return source;
    }

    private static HeronTopicSignal signal(String type, BigDecimal value) {
        HeronTopicSignal signal = new HeronTopicSignal();
        signal.setId(1L);
        signal.setSignalType(type);
        signal.setNormalizedValue(value);
        signal.setObservedAt(LocalDateTime.now(ZoneOffset.UTC));
        return signal;
    }
}
