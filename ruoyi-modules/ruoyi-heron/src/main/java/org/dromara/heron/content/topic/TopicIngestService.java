package org.dromara.heron.content.topic;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.domain.HeronTopicSignal;
import org.dromara.heron.domain.HeronTopicSource;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronTopicMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSignalMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSourceMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;

/** 适配现有 Hot/RSS/Knowledge/Data 来源，写入主题、来源和原始信号。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TopicIngestService {

    private final HeronTopicMapper topics;
    private final HeronTopicSourceMapper sources;
    private final HeronTopicSignalMapper signals;

    @Transactional(rollbackFor = Exception.class)
    public HeronTopic upsert(TopicCandidate candidate, long actor) {
        if (candidate == null || candidate.title() == null || candidate.title().isBlank()) {
            throw new HeronBusinessException(400, "topic_title_invalid", "主题标题不能为空");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        String title = candidate.title().strip();
        String canonicalKey = TopicNormalizer.canonicalKey(title);
        HeronTopic topic = topics.selectOne(QueryBuilder.lambda(HeronTopic.class)
            .eq(HeronTopic::getCanonicalKey, canonicalKey).build());
        if (topic == null) {
            topic = new HeronTopic();
            topic.setId(IdUtil.getSnowflakeNextId());
            topic.setCanonicalKey(canonicalKey);
            topic.setTitle(title);
            topic.setCategory(candidate.category());
            topic.setEntityKeys(TopicNormalizer.entityKeys(title));
            topic.setStatus("ACTIVE");
            topic.setFirstSeenAt(candidate.publishedAt() == null ? now : candidate.publishedAt());
            topic.setLastSeenAt(now);
            topic.setCreateBy(actor);
            topic.setUpdateBy(actor);
            topic.setCreateTime(now);
            topic.setUpdateTime(now);
            topics.insert(topic);
        } else {
            topic.setLastSeenAt(now);
            topic.setUpdateBy(actor);
            topic.setUpdateTime(now);
            topics.updateById(topic);
        }

        String sourceItemId = candidate.sourceItemId() == null || candidate.sourceItemId().isBlank()
            ? DigestUtil.sha256Hex((Objects.toString(candidate.sourceType(), "HOT") + "|"
                + Objects.toString(candidate.url(), "") + "|" + title))
            : candidate.sourceItemId().strip();
        String sourceType = candidate.sourceType() == null || candidate.sourceType().isBlank()
            ? "HOT" : candidate.sourceType().strip().toUpperCase();
        HeronTopicSource source = sources.selectOne(QueryBuilder.lambda(HeronTopicSource.class)
            .eq(HeronTopicSource::getSourceType, sourceType)
            .eq(HeronTopicSource::getSourceItemId, sourceItemId).build());
        if (source == null) {
            source = new HeronTopicSource();
            source.setId(IdUtil.getSnowflakeNextId());
            source.setTopicId(topic.getId());
            source.setSourceItemId(sourceItemId);
            source.setSourceType(sourceType);
            source.setTitle(title);
            source.setUrl(candidate.url());
            source.setPublisher(candidate.publisher());
            source.setRankNo(candidate.rankNo());
            source.setPublishedAt(candidate.publishedAt());
            source.setBodyStatus(normalizeBodyStatus(candidate.bodyStatus()));
            source.setCreateBy(actor);
            source.setUpdateBy(actor);
            source.setCreateTime(now);
            source.setUpdateTime(now);
            sources.insert(source);
        } else {
            if (!Objects.equals(source.getTopicId(), topic.getId())) {
                throw new HeronBusinessException(409, "topic_source_conflict", "同一来源条目不能同时属于两个主题");
            }
            source.setRankNo(candidate.rankNo());
            source.setBodyStatus(normalizeBodyStatus(candidate.bodyStatus()));
            source.setUpdateBy(actor);
            source.setUpdateTime(now);
            sources.updateById(source);
        }

        if (candidate.heat() != null) {
            recordSignal(topic.getId(), "HEAT", BigDecimal.valueOf(candidate.heat()), "1h", actor, now);
        }
        if (candidate.rankNo() != null) {
            recordSignal(topic.getId(), "RANK", BigDecimal.valueOf(candidate.rankNo()), "1h", actor, now);
        }
        log.info("Topic 已接收 canonicalKey={} sourceType={} sourceItemId={}", canonicalKey, sourceType, sourceItemId);
        return topic;
    }

    private void recordSignal(long topicId, String type, BigDecimal raw, String window, long actor, LocalDateTime now) {
        HeronTopicSignal signal = new HeronTopicSignal();
        signal.setId(IdUtil.getSnowflakeNextId());
        signal.setTopicId(topicId);
        signal.setSignalType(type);
        signal.setObservedAt(now);
        signal.setRawValue(raw);
        signal.setNormalizedValue(normalize(type, raw));
        signal.setWindowKey(window);
        signal.setVersion("topic-ingest-v2");
        signal.setCreateBy(actor);
        signal.setUpdateBy(actor);
        signal.setCreateTime(now);
        signal.setUpdateTime(now);
        signals.insert(signal);
    }

    private static BigDecimal normalize(String type, BigDecimal raw) {
        if (raw == null) return null;
        double value = "RANK".equals(type) ? 1 - Math.min(raw.doubleValue(), 50) / 50.0
            : Math.min(raw.doubleValue(), 100) / 100.0;
        return BigDecimal.valueOf(Math.max(0, Math.min(1, value))).setScale(6, RoundingMode.HALF_UP);
    }

    private static String normalizeBodyStatus(String status) {
        if (status == null || status.isBlank()) return "UNKNOWN";
        String value = status.strip().toUpperCase();
        return switch (value) {
            case "TOPIC_ONLY", "FETCHED", "FAILED" -> value;
            default -> "UNKNOWN";
        };
    }
}
