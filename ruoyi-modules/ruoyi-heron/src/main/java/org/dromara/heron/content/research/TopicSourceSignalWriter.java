package org.dromara.heron.content.research;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronTopicSignal;
import org.dromara.heron.domain.HeronTopicSource;
import org.dromara.heron.persistence.mapper.HeronTopicSignalMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSourceMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 研究草稿的幂等写入：来源按 {@code sourceType + sourceItemId} 查重，重复只更新状态，
 * 不另插一行；信号按 {@code 来源 + 信号类型 + 指标键 + 窗口 + 观测时刻} 查重，
 * 同一身份重复 resolve 不产生重复信号行。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TopicSourceSignalWriter {

    private final HeronTopicSourceMapper sourceMapper;
    private final HeronTopicSignalMapper signalMapper;

    @Transactional(rollbackFor = Exception.class)
    public long record(long topicId, ResearchOutcome outcome, long actor) {
        TopicSourceDraft draft = outcome.source();
        HeronTopicSource existing = sourceMapper.selectOne(
            QueryBuilder.lambda(HeronTopicSource.class)
                .eq(HeronTopicSource::getSourceType, draft.sourceType())
                .eq(HeronTopicSource::getSourceItemId, draft.sourceItemId())
                .build());

        long sourceId;
        if (existing == null) {
            HeronTopicSource source = new HeronTopicSource();
            source.setTopicId(topicId);
            source.setSourceType(draft.sourceType());
            source.setSourceItemId(draft.sourceItemId());
            source.setTitle(draft.title());
            source.setUrl(draft.url());
            source.setPublisher(draft.publisher());
            source.setRankNo(draft.rankNo());
            source.setPublishedAt(draft.publishedAt());
            source.setBodyStatus(draft.bodyStatus());
            source.setLegacyCandidateId(draft.legacyCandidateId());
            source.setCreateBy(actor);
            source.setCreateTime(LocalDateTime.now(ZoneOffset.UTC));
            sourceMapper.insert(source);
            sourceId = source.getId();
        } else {
            sourceId = existing.getId();
            existing.setRankNo(draft.rankNo());
            existing.setBodyStatus(draft.bodyStatus());
            if (draft.title() != null) existing.setTitle(draft.title());
            if (draft.url() != null) existing.setUrl(draft.url());
            existing.setUpdateBy(actor);
            existing.setUpdateTime(LocalDateTime.now(ZoneOffset.UTC));
            sourceMapper.updateById(existing);
        }

        LocalDateTime observedAt = outcome.pkg().fetchedAt();
        for (SignalDraft signal : outcome.signals()) {
            if (isDuplicate(sourceId, signal, observedAt)) {
                log.debug("信号已存在，跳过重复写入 sourceId={} type={} metric={}",
                    sourceId, signal.signalType(), signal.metricKey());
                continue;
            }
            HeronTopicSignal row = new HeronTopicSignal();
            row.setTopicId(topicId);
            row.setTopicSourceId(sourceId);
            row.setSignalType(signal.signalType());
            row.setMetricKey(signal.metricKey());
            row.setUnit(signal.unit());
            row.setWindowKey(signal.windowKey());
            row.setRawValue(signal.rawValue());
            row.setVersion(signal.version());
            row.setMetadataJson(signal.metadataJson());
            row.setObservedAt(observedAt);
            row.setCreateBy(actor);
            row.setCreateTime(LocalDateTime.now(ZoneOffset.UTC));
            signalMapper.insert(row);
        }
        return sourceId;
    }

    private boolean isDuplicate(long sourceId, SignalDraft signal, LocalDateTime observedAt) {
        return signalMapper.selectOne(
            QueryBuilder.lambda(HeronTopicSignal.class)
                .eq(HeronTopicSignal::getTopicSourceId, sourceId)
                .eq(HeronTopicSignal::getSignalType, signal.signalType())
                .eq(signal.metricKey() != null, HeronTopicSignal::getMetricKey, signal.metricKey())
                .eq(signal.windowKey() != null, HeronTopicSignal::getWindowKey, signal.windowKey())
                .eq(HeronTopicSignal::getObservedAt, observedAt)
                .build()) != null;
    }
}
