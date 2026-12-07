package org.dromara.heron.content.topic;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.TopicEngineProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.domain.HeronTopicSignal;
import org.dromara.heron.domain.HeronTopicSnapshot;
import org.dromara.heron.domain.HeronTopicSnapshotItem;
import org.dromara.heron.domain.HeronTopicSource;
import org.dromara.heron.persistence.mapper.HeronTopicMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSignalMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSnapshotItemMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSnapshotMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSourceMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 冻结候选与信号，生成不可变快照；人工改判也生成新快照而不是改旧行。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TopicSnapshotService {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final HeronTopicMapper topics;
    private final HeronTopicSourceMapper sources;
    private final HeronTopicSignalMapper signals;
    private final HeronTopicSnapshotMapper snapshots;
    private final HeronTopicSnapshotItemMapper items;
    private final TopicFeatureScorer scorer;
    private final TopicEngineProperties policy;

    @Transactional(rollbackFor = Exception.class)
    public SnapshotView create(List<Long> topicIds, int limit, long actor) {
        int size = Math.max(1, Math.min(limit <= 0 ? policy.getSnapshotSize() : limit, policy.getMaxSnapshotItems()));
        var query = QueryBuilder.lambda(HeronTopic.class).eq(HeronTopic::getStatus, "ACTIVE");
        if (topicIds != null && !topicIds.isEmpty()) query.in(HeronTopic::getId, topicIds);
        // 先取完整候选池再评分；旧实现先按 lastSeen 截 50 条，最新但低质的主题会把高质主题挤出池子。
        // 这里只保留一个安全上限，防止一次冻结把整库读进内存，并在触顶时明确告警。
        int scanLimit = Math.max(size, policy.getMaxSnapshotItems());
        query.orderByDesc(HeronTopic::getLastSeenAt).orderByDesc(HeronTopic::getId).last("LIMIT " + scanLimit);
        List<HeronTopic> pool = topics.selectList(query.build());
        if (pool.isEmpty()) {
            throw new HeronBusinessException(409, "topic_pool_empty", "没有可冻结的活跃主题");
        }
        if (pool.size() >= scanLimit) {
            log.warn("Topic 冻结候选触达安全上限 {}，可能存在未参与评分的活跃主题", scanLimit);
        }
        Map<Long, List<HeronTopicSource>> sourcesByTopic = loadSources(pool);
        Map<Long, List<HeronTopicSignal>> signalsByTopic = loadSignals(pool);
        Map<Long, TopicFeatureScorer.Result> scored = new LinkedHashMap<>();
        for (HeronTopic topic : pool) {
            scored.put(topic.getId(), scorer.score(topic,
                sourcesByTopic.getOrDefault(topic.getId(), List.of()),
                signalsByTopic.getOrDefault(topic.getId(), List.of())));
        }

        ObjectNode input = JSON.createObjectNode();
        input.put("strategyVersion", policy.getStrategyVersion());
        input.put("scorerVersion", TopicFeatureScorer.VERSION);
        ArrayNode topicArray = input.putArray("topics");
        // hash 输入按 canonicalKey 排序，而不是按查询顺序；同一批主题重新查询必须得到同一 hash。
        for (HeronTopic topic : pool.stream()
            .sorted(Comparator.comparing(HeronTopic::getCanonicalKey)).toList()) {
            TopicFeatureScorer.Result result = scored.get(topic.getId());
            ObjectNode node = topicArray.addObject();
            node.put("id", topic.getId()).put("canonicalKey", topic.getCanonicalKey())
                .put("title", topic.getTitle()).put("category", Objects.toString(topic.getCategory(), ""))
                .put("lastSeenAt", Objects.toString(topic.getLastSeenAt(), ""))
                .put("score", result.score()).put("decision", result.decision())
                .put("rejectCode", Objects.toString(result.rejectCode(), ""));
            ArrayNode sourceArray = node.putArray("sources");
            for (HeronTopicSource source : sourcesByTopic.getOrDefault(topic.getId(), List.of()).stream()
                .sorted(Comparator.comparing(HeronTopicSource::getSourceType)
                    .thenComparing(HeronTopicSource::getSourceItemId)).toList()) {
                sourceArray.addObject().put("id", source.getId()).put("sourceType", source.getSourceType())
                    .put("sourceItemId", source.getSourceItemId()).put("publisher", source.getPublisher())
                    .put("rankNo", source.getRankNo()).put("bodyStatus", source.getBodyStatus());
            }
            ArrayNode signalArray = node.putArray("signals");
            for (HeronTopicSignal signal : signalsByTopic.getOrDefault(topic.getId(), List.of()).stream()
                .sorted(Comparator.comparing(HeronTopicSignal::getSignalType)
                    .thenComparing(HeronTopicSignal::getObservedAt)).toList()) {
                signalArray.addObject().put("id", signal.getId()).put("type", signal.getSignalType())
                    .put("observedAt", Objects.toString(signal.getObservedAt(), ""))
                    .put("raw", signal.getRawValue()).put("normalized", signal.getNormalizedValue())
                    .put("window", signal.getWindowKey()).put("version", signal.getVersion());
            }
            node.set("features", result.features());
        }
        String canonical = TopicNormalizer.canonicalJson(input);
        String hash = DigestUtil.sha256Hex(canonical);
        HeronTopicSnapshot existing = snapshots.selectOne(QueryBuilder.lambda(HeronTopicSnapshot.class)
            .eq(HeronTopicSnapshot::getSnapshotHash, hash).build());
        if (existing != null) return view(existing);

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronTopicSnapshot snapshot = new HeronTopicSnapshot();
        snapshot.setId(IdUtil.getSnowflakeNextId());
        snapshot.setSnapshotHash(hash);
        snapshot.setInputJson(canonical);
        snapshot.setStrategyVersion(policy.getStrategyVersion());
        snapshot.setItemCount(pool.size());
        snapshot.setCreatedAt(now);
        snapshot.setCreateBy(actor);
        snapshot.setUpdateBy(actor);
        snapshot.setCreateTime(now);
        snapshot.setUpdateTime(now);
        snapshots.insert(snapshot);
        pool.stream()
            .sorted(Comparator.comparing((HeronTopic topic) -> scored.get(topic.getId()).score()).reversed()
                .thenComparing(HeronTopic::getCanonicalKey))
            .forEach(topic -> insertItem(snapshot.getId(), topic,
                sourcesByTopic.getOrDefault(topic.getId(), List.of()),
                scored.get(topic.getId()), actor, now));
        log.info("Topic 快照已冻结 snapshotId={} items={} hash={}", snapshot.getId(), snapshot.getItemCount(),
            shortHash(hash));
        return view(snapshot);
    }

    private static String shortHash(String hash) {
        return hash == null || hash.length() <= 12 ? Objects.toString(hash, "") : hash.substring(0, 12);
    }

    /** 人工改判生成派生快照；旧快照和旧决策保持可审计。 */
    @Transactional(rollbackFor = Exception.class)
    public SnapshotView manualDecision(long snapshotId, long topicId, String decision, String angle,
                                       String reason, long actor) {
        String normalized = decision == null ? "" : decision.strip().toUpperCase();
        if (!List.of("ARTICLE", "VIDEO", "HOLD", "REJECT").contains(normalized)) {
            throw new HeronBusinessException(400, "topic_decision_invalid", "决策必须是 ARTICLE/VIDEO/HOLD/REJECT");
        }
        HeronTopicSnapshot parent = snapshots.selectById(snapshotId);
        if (parent == null) throw new HeronBusinessException(404, "topic_snapshot_not_found", "选题快照不存在");
        List<HeronTopicSnapshotItem> parentItems = items.selectList(QueryBuilder.lambda(HeronTopicSnapshotItem.class)
            .eq(HeronTopicSnapshotItem::getSnapshotId, snapshotId).build());
        HeronTopicSnapshotItem target = parentItems.stream().filter(i -> i.getTopicId() == topicId).findFirst()
            .orElseThrow(() -> new HeronBusinessException(404, "topic_snapshot_item_not_found", "快照中没有该主题"));
        String hash = DigestUtil.sha256Hex(parent.getSnapshotHash() + "|manual|" + topicId + "|" + normalized
            + "|" + Objects.toString(angle, "") + "|" + Objects.toString(reason, "") + "|" + IdUtil.getSnowflakeNextId());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronTopicSnapshot snapshot = new HeronTopicSnapshot();
        snapshot.setId(IdUtil.getSnowflakeNextId());
        snapshot.setSnapshotHash(hash);
        snapshot.setInputJson(parent.getInputJson());
        snapshot.setStrategyVersion(parent.getStrategyVersion() + "-manual");
        snapshot.setItemCount(parentItems.size());
        snapshot.setCreatedAt(now);
        snapshot.setCreateBy(actor);
        snapshot.setUpdateBy(actor);
        snapshot.setCreateTime(now);
        snapshot.setUpdateTime(now);
        snapshots.insert(snapshot);
        for (HeronTopicSnapshotItem source : parentItems) {
            HeronTopicSnapshotItem copy = copyItem(source);
            copy.setId(IdUtil.getSnowflakeNextId());
            copy.setSnapshotId(snapshot.getId());
            copy.setCreatedAt(now);
            copy.setCreateBy(actor);
            copy.setUpdateBy(actor);
            copy.setCreateTime(now);
            copy.setUpdateTime(now);
            if (copy.getTopicId() == topicId) {
                copy.setDecision(normalized);
                if (angle != null && !angle.isBlank()) copy.setAngle(angle.strip());
                copy.setRejectCode("HOLD".equals(normalized) || "REJECT".equals(normalized) ? "TOPIC_MANUAL" : null);
                ObjectNode explanation = JSON.createObjectNode();
                explanation.put("manual", true);
                explanation.put("reason", Objects.toString(reason, ""));
                explanation.put("parentSnapshotId", parent.getId());
                copy.setScoreExplanation(explanation.toString());
            }
            items.insert(copy);
        }
        return view(snapshot);
    }

    public SnapshotView get(long snapshotId) {
        HeronTopicSnapshot snapshot = snapshots.selectById(snapshotId);
        if (snapshot == null) throw new HeronBusinessException(404, "topic_snapshot_not_found", "选题快照不存在");
        return view(snapshot);
    }

    public List<HeronTopicSnapshot> recent(int limit) {
        return snapshots.selectList(QueryBuilder.lambda(HeronTopicSnapshot.class)
            .orderByDesc(HeronTopicSnapshot::getCreatedAt).last("LIMIT " + Math.max(1, Math.min(limit, 100))).build());
    }

    private SnapshotView view(HeronTopicSnapshot snapshot) {
        List<HeronTopicSnapshotItem> rows = items.selectList(QueryBuilder.lambda(HeronTopicSnapshotItem.class)
            .eq(HeronTopicSnapshotItem::getSnapshotId, snapshot.getId())
            .orderByDesc(HeronTopicSnapshotItem::getScore).build());
        Map<Long, HeronTopic> topicMap = new LinkedHashMap<>();
        if (!rows.isEmpty()) {
            topics.selectBatchIds(rows.stream().map(HeronTopicSnapshotItem::getTopicId).distinct().toList())
                .forEach(topic -> topicMap.put(topic.getId(), topic));
        }
        List<SnapshotItemView> views = new ArrayList<>();
        for (HeronTopicSnapshotItem row : rows) {
            HeronTopic topic = topicMap.get(row.getTopicId());
            views.add(new SnapshotItemView(row, topic == null ? "已归档主题" : topic.getTitle(),
                topic == null ? null : topic.getCategory()));
        }
        return new SnapshotView(snapshot, views);
    }

    private Map<Long, List<HeronTopicSource>> loadSources(List<HeronTopic> pool) {
        List<HeronTopicSource> all = sources.selectList(QueryBuilder.lambda(HeronTopicSource.class)
            .in(HeronTopicSource::getTopicId, pool.stream().map(HeronTopic::getId).toList())
            .orderByAsc(HeronTopicSource::getId).build());
        Map<Long, List<HeronTopicSource>> map = new LinkedHashMap<>();
        all.forEach(source -> map.computeIfAbsent(source.getTopicId(), key -> new ArrayList<>()).add(source));
        return map;
    }

    private Map<Long, List<HeronTopicSignal>> loadSignals(List<HeronTopic> pool) {
        List<HeronTopicSignal> all = signals.selectList(QueryBuilder.lambda(HeronTopicSignal.class)
            .in(HeronTopicSignal::getTopicId, pool.stream().map(HeronTopic::getId).toList())
            // 只取最近 7 天：评分只看当前窗口，历史信号留在库里审计，不拖慢冻结。
            .ge(HeronTopicSignal::getObservedAt, LocalDateTime.now(ZoneOffset.UTC).minusDays(7))
            .orderByDesc(HeronTopicSignal::getObservedAt).orderByDesc(HeronTopicSignal::getId).build());
        Map<Long, List<HeronTopicSignal>> map = new LinkedHashMap<>();
        all.forEach(signal -> map.computeIfAbsent(signal.getTopicId(), key -> new ArrayList<>()).add(signal));
        return map;
    }

    private void insertItem(long snapshotId, HeronTopic topic, List<HeronTopicSource> sourceList,
                            TopicFeatureScorer.Result scored, long actor, LocalDateTime now) {
        HeronTopicSnapshotItem item = new HeronTopicSnapshotItem();
        item.setId(IdUtil.getSnowflakeNextId());
        item.setSnapshotId(snapshotId);
        item.setTopicId(topic.getId());
        item.setFeaturesJson(scored.features().toString());
        item.setScore(scored.score());
        item.setDecision(scored.decision());
        item.setAngle(scored.angle());
        item.setReaderPromise(scored.readerPromise());
        item.setEvidenceBudget(JSON.createObjectNode().put("sourceCount", sourceList.size())
            .put("fetchedCount", sourceList.stream().filter(s -> "FETCHED".equals(s.getBodyStatus())).count())
            .toString());
        item.setVisualPotential(scored.visualPotential());
        item.setRiskFlags(JSON.valueToTree(scored.riskFlags()).toString());
        item.setScoreExplanation(scored.explanation().toString());
        item.setRejectCode(scored.rejectCode());
        item.setCreatedAt(now);
        item.setCreateBy(actor);
        item.setUpdateBy(actor);
        item.setCreateTime(now);
        item.setUpdateTime(now);
        items.insert(item);
    }

    private static HeronTopicSnapshotItem copyItem(HeronTopicSnapshotItem source) {
        HeronTopicSnapshotItem copy = new HeronTopicSnapshotItem();
        copy.setTopicId(source.getTopicId());
        copy.setFeaturesJson(source.getFeaturesJson());
        copy.setScore(source.getScore());
        copy.setDecision(source.getDecision());
        copy.setAngle(source.getAngle());
        copy.setReaderPromise(source.getReaderPromise());
        copy.setEvidenceBudget(source.getEvidenceBudget());
        copy.setVisualPotential(source.getVisualPotential());
        copy.setRiskFlags(source.getRiskFlags());
        copy.setScoreExplanation(source.getScoreExplanation());
        copy.setRejectCode(source.getRejectCode());
        return copy;
    }

    public record SnapshotItemView(HeronTopicSnapshotItem item, String topicTitle, String category) {
    }

    public record SnapshotView(HeronTopicSnapshot snapshot, List<SnapshotItemView> items) {
        public SnapshotView {
            items = List.copyOf(items.stream().sorted(Comparator.comparing(
                (SnapshotItemView view) -> view.item().getScore()).reversed()).toList());
        }
    }
}
