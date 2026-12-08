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

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 冻结候选与信号，生成不可变快照；人工改判也生成新快照而不是改旧行。
 *
 * <p>评分顺序：先对有界扫描池里的全部候选分别计算 ARTICLE / VIDEO 两条线的特征与硬门，
 * 再按产品线各自排序截取配额，最后取并集写 items；不让前 N 条新闻挤掉全部视频候选。
 * 扫描窗口、扫描上限、是否截断、分线配额与排除原因都冻结进 {@code inputJson} 与项解释。
 */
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
        // limit 参数保留给控制器兼容；候选规模由 scanLimit 与分线配额控制，不再在评分前做全池截断。
        int scanLimit = Math.max(1, Math.min(policy.getSnapshotScanLimit(), policy.getMaxSnapshotItems()));
        int articleLimit = Math.max(1, policy.getSnapshotArticleLimit());
        int videoLimit = Math.max(1, policy.getSnapshotVideoLimit());
        int windowHours = Math.max(1, policy.getSnapshotScanWindowHours());
        LocalDateTime windowStart = LocalDateTime.now(ZoneOffset.UTC).minusHours(windowHours);

        var query = QueryBuilder.lambda(HeronTopic.class).eq(HeronTopic::getStatus, "ACTIVE")
            .ge(HeronTopic::getFirstSeenAt, windowStart);
        if (topicIds != null && !topicIds.isEmpty()) query.in(HeronTopic::getId, topicIds);
        // 查询排序必须确定性：事件时间倒序，同分按 ID 倒序；扫描上限只是内存保护，不在评分前截断产品线。
        query.orderByDesc(HeronTopic::getFirstSeenAt).orderByDesc(HeronTopic::getId).last("LIMIT " + scanLimit);
        List<HeronTopic> pool = topics.selectList(query.build());
        if (pool.isEmpty()) {
            throw new HeronBusinessException(409, "topic_pool_empty", "没有可冻结的活跃主题");
        }
        boolean truncated = pool.size() >= scanLimit;
        if (truncated) {
            log.warn("Topic 冻结候选触达扫描上限 {}，存在未参与评分的活跃主题", scanLimit);
        }

        Map<Long, List<HeronTopicSource>> sourcesByTopic = loadSources(pool);
        Map<Long, List<HeronTopicSignal>> signalsByTopic = loadSignals(pool);
        List<ScoredCandidate> scored = new ArrayList<>();
        for (HeronTopic topic : pool) {
            List<HeronTopicSource> sourceList = sourcesByTopic.getOrDefault(topic.getId(), List.of());
            List<HeronTopicSignal> signalList = signalsByTopic.getOrDefault(topic.getId(), List.of());
            scored.add(new ScoredCandidate(topic, sourceList, signalList,
                scorer.scoreForLine("ARTICLE", topic, sourceList, signalList),
                scorer.scoreForLine("VIDEO", topic, sourceList, signalList)));
        }

        // 分线独立截取配额：先过硬门与适配分排序，再各自取前 N。
        List<ScoredCandidate> articleSelected = selectLine(scored, true, articleLimit);
        List<ScoredCandidate> videoSelected = selectLine(scored, false, videoLimit);
        Map<Long, ScoredCandidate> byTopic = new LinkedHashMap<>();
        for (ScoredCandidate candidate : scored) byTopic.put(candidate.topic().getId(), candidate);
        Set<Long> articleIds = Set.copyOf(articleSelected.stream().map(c -> c.topic().getId()).toList());
        Set<Long> videoIds = Set.copyOf(videoSelected.stream().map(c -> c.topic().getId()).toList());

        ObjectNode input = JSON.createObjectNode();
        input.put("strategyVersion", policy.getStrategyVersion());
        input.put("scorerVersion", TopicFeatureScorer.VERSION);
        input.put("scanWindowHours", windowHours);
        input.put("scanLimit", scanLimit);
        input.put("articleLimit", articleLimit);
        input.put("videoLimit", videoLimit);
        input.put("truncated", truncated);
        ArrayNode topicArray = input.putArray("topics");
        // hash 输入按 canonicalKey 排序，而不是按查询顺序；同一批主题重新查询必须得到同一 hash。
        for (ScoredCandidate candidate : scored.stream()
            .sorted(Comparator.comparing(c -> c.topic().getCanonicalKey())).toList()) {
            topicArray.add(buildTopicNode(candidate));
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
        List<ScoredCandidate> union = new ArrayList<>();
        for (ScoredCandidate candidate : scored) {
            if (articleIds.contains(candidate.topic().getId()) || videoIds.contains(candidate.topic().getId())) {
                union.add(candidate);
            }
        }
        snapshot.setItemCount(union.size());
        snapshot.setCreatedAt(now);
        snapshot.setCreateBy(actor);
        snapshot.setUpdateBy(actor);
        snapshot.setCreateTime(now);
        snapshot.setUpdateTime(now);
        snapshots.insert(snapshot);

        union.stream()
            .sorted(Comparator.comparing((ScoredCandidate c) -> selectedScore(c,
                    articleIds.contains(c.topic().getId()), videoIds.contains(c.topic().getId()))).reversed()
                .thenComparing(c -> c.topic().getCanonicalKey()))
            .forEach(candidate -> insertItem(snapshot.getId(), candidate,
                articleIds.contains(candidate.topic().getId()), videoIds.contains(candidate.topic().getId()),
                actor, now));
        log.info("Topic 快照已冻结 snapshotId={} items={} scan={} truncated={} hash={}", snapshot.getId(),
            snapshot.getItemCount(), pool.size(), truncated, shortHash(hash));
        return view(snapshot);
    }

    /** 人工改判生成派生快照；旧快照和旧决策保持可审计，不回写父快照任何字段。 */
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
        if (parentItems.stream().noneMatch(i -> i.getTopicId() == topicId)) {
            throw new HeronBusinessException(404, "topic_snapshot_item_not_found", "快照中没有该主题");
        }
        String cleanAngle = angle == null ? "" : angle.strip();
        String cleanReason = reason == null ? "" : reason.strip();

        // 人工改判也是可重放输入：父快照、主题、决策、角度、理由和操作者必须完整进入规范化 Hash，
        // 不能混入随机 Snowflake，否则同一改判重复提交会生成不同快照。
        ObjectNode parentInput = parseInput(parent.getInputJson());
        ObjectNode override = parentInput.putObject("manualOverride");
        override.put("parentSnapshotId", parent.getId());
        override.put("parentSnapshotHash", Objects.toString(parent.getSnapshotHash(), ""));
        override.put("topicId", topicId);
        override.put("decision", normalized);
        override.put("angle", cleanAngle);
        override.put("reason", cleanReason);
        override.put("operatorId", actor);
        String canonical = TopicNormalizer.canonicalJson(parentInput);
        String hash = DigestUtil.sha256Hex(canonical);
        HeronTopicSnapshot existing = snapshots.selectOne(QueryBuilder.lambda(HeronTopicSnapshot.class)
            .eq(HeronTopicSnapshot::getSnapshotHash, hash).build());
        if (existing != null) return view(existing);

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronTopicSnapshot snapshot = new HeronTopicSnapshot();
        snapshot.setId(IdUtil.getSnowflakeNextId());
        snapshot.setSnapshotHash(hash);
        snapshot.setInputJson(canonical);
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
                if (!cleanAngle.isBlank()) copy.setAngle(cleanAngle);
                copy.setRejectCode("HOLD".equals(normalized) || "REJECT".equals(normalized) ? "TOPIC_MANUAL" : null);
                ObjectNode explanation = JSON.createObjectNode();
                explanation.put("manual", true);
                explanation.put("reason", cleanReason);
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

    private static List<ScoredCandidate> selectLine(List<ScoredCandidate> scored, boolean article, int quota) {
        return scored.stream()
            .filter(c -> article ? c.article().eligible() : c.video().eligible())
            .sorted(Comparator.comparing((ScoredCandidate c) -> article ? c.article().score() : c.video().score())
                .reversed().thenComparing(c -> c.topic().getCanonicalKey()))
            .limit(quota)
            .toList();
    }

    private static BigDecimal selectedScore(ScoredCandidate candidate, boolean articleSelected, boolean videoSelected) {
        BigDecimal articleScore = articleSelected ? candidate.article().score() : null;
        BigDecimal videoScore = videoSelected ? candidate.video().score() : null;
        if (articleScore == null) return videoScore == null ? BigDecimal.ZERO : videoScore;
        if (videoScore == null) return articleScore;
        return articleScore.compareTo(videoScore) >= 0 ? articleScore : videoScore;
    }

    private ObjectNode buildTopicNode(ScoredCandidate candidate) {
        HeronTopic topic = candidate.topic();
        ObjectNode node = JSON.createObjectNode();
        node.put("id", topic.getId()).put("canonicalKey", topic.getCanonicalKey())
            .put("title", topic.getTitle()).put("category", Objects.toString(topic.getCategory(), ""))
            .put("eventAt", Objects.toString(eventAt(topic, candidate.sourceList()), ""));
        ArrayNode sourceArray = node.putArray("sources");
        candidate.sourceList().stream()
            .sorted(Comparator.comparing(HeronTopicSource::getSourceType)
                .thenComparing(HeronTopicSource::getSourceItemId)).toList()
            .forEach(source -> sourceArray.addObject().put("id", source.getId())
                .put("sourceType", source.getSourceType()).put("sourceItemId", source.getSourceItemId())
                .put("publisher", source.getPublisher()).put("rankNo", source.getRankNo())
                .put("bodyStatus", source.getBodyStatus()));
        ArrayNode signalArray = node.putArray("signals");
        candidate.signalList().stream()
            .sorted(Comparator.comparing(HeronTopicSignal::getSignalType)
                .thenComparing(HeronTopicSignal::getObservedAt)).toList()
            .forEach(signal -> signalArray.addObject().put("id", signal.getId())
                .put("type", signal.getSignalType())
                .put("observedAt", Objects.toString(signal.getObservedAt(), ""))
                .put("raw", signal.getRawValue()).put("normalized", signal.getNormalizedValue())
                .put("window", signal.getWindowKey()).put("version", signal.getVersion()));
        ObjectNode lines = node.putObject("lines");
        lines.set("ARTICLE", candidate.article().explanation());
        lines.set("VIDEO", candidate.video().explanation());
        return node;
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

    private void insertItem(long snapshotId, ScoredCandidate candidate, boolean articleSelected,
                            boolean videoSelected, long actor, LocalDateTime now) {
        HeronTopic topic = candidate.topic();
        TopicFeatureScorer.LineResult article = candidate.article();
        TopicFeatureScorer.LineResult video = candidate.video();
        HeronTopicSnapshotItem item = new HeronTopicSnapshotItem();
        item.setId(IdUtil.getSnowflakeNextId());
        item.setSnapshotId(snapshotId);
        item.setTopicId(topic.getId());

        ObjectNode features = JSON.createObjectNode();
        features.set("ARTICLE", article.features());
        features.set("VIDEO", video.features());
        item.setFeaturesJson(features.toString());

        BigDecimal score = selectedScore(candidate, articleSelected, videoSelected);
        String decision;
        String rejectCode;
        if (articleSelected && videoSelected) {
            decision = article.score().compareTo(video.score()) >= 0 ? "ARTICLE" : "VIDEO";
            rejectCode = null;
        } else if (articleSelected) {
            decision = "ARTICLE";
            rejectCode = null;
        } else if (videoSelected) {
            decision = "VIDEO";
            rejectCode = null;
        } else {
            decision = "HOLD";
            rejectCode = firstReject(article.rejectCode(), video.rejectCode());
        }
        item.setScore(score);
        item.setDecision(decision);
        item.setAngle(articleSelected ? article.angle() : video.angle());
        item.setReaderPromise(articleSelected ? article.readerPromise() : video.readerPromise());
        item.setEvidenceBudget(JSON.createObjectNode().put("sourceCount", candidate.sourceList().size())
            .put("fetchedCount", candidate.sourceList().stream().filter(s -> "FETCHED".equals(s.getBodyStatus())).count())
            .toString());
        item.setVisualPotential(video.visualPotential());
        List<String> riskFlags = new ArrayList<>(article.riskFlags());
        video.riskFlags().forEach(flag -> {
            if (!riskFlags.contains(flag)) riskFlags.add(flag);
        });
        item.setRiskFlags(JSON.valueToTree(riskFlags).toString());

        ObjectNode explanation = JSON.createObjectNode();
        explanation.put("scorerVersion", TopicFeatureScorer.VERSION);
        explanation.put("sourceType", article.sourceType());
        explanation.put("accountProfileVersion", article.accountProfileVersion());
        ObjectNode lines = explanation.putObject("lines");
        lines.set("ARTICLE", article.explanation());
        lines.set("VIDEO", video.explanation());
        ObjectNode selection = explanation.putObject("selection");
        selection.put("selectedLine", decision);
        selection.put("articleRejectCode", Objects.toString(article.rejectCode(), ""));
        selection.put("videoRejectCode", Objects.toString(video.rejectCode(), ""));
        selection.put("articleQuota", articleSelected ? "SELECTED" : quotaOrGate(article));
        selection.put("videoQuota", videoSelected ? "SELECTED" : quotaOrGate(video));
        item.setScoreExplanation(explanation.toString());
        item.setRejectCode(rejectCode);
        item.setCreatedAt(now);
        item.setCreateBy(actor);
        item.setUpdateBy(actor);
        item.setCreateTime(now);
        item.setUpdateTime(now);
        items.insert(item);
    }

    /** 适用但未进配额：TOPIC_LINE_QUOTA_EXCEEDED；硬门未过：沿用线级 rejectCode；不适用记 TOPIC_LINE_NOT_APPLICABLE。 */
    private static String quotaOrGate(TopicFeatureScorer.LineResult line) {
        if (line.gatePassed() && !line.eligible()) return "TOPIC_LINE_LOW_SCORE";
        if (!line.gatePassed()) {
            return "TOPIC_LINE_NOT_APPLICABLE".equals(line.rejectCode())
                ? "TOPIC_LINE_NOT_APPLICABLE" : Objects.toString(line.rejectCode(), "TOPIC_LINE_NOT_APPLICABLE");
        }
        return "TOPIC_LINE_QUOTA_EXCEEDED";
    }

    private static String firstReject(String articleReject, String videoReject) {
        if (articleReject != null && !articleReject.isBlank()) return articleReject;
        return videoReject;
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

    private static LocalDateTime eventAt(HeronTopic topic, List<HeronTopicSource> sources) {
        LocalDateTime publishedAt = sources == null ? null : sources.stream()
            .map(HeronTopicSource::getPublishedAt).filter(Objects::nonNull)
            .max(LocalDateTime::compareTo).orElse(null);
        if (publishedAt != null) return publishedAt;
        return topic.getFirstSeenAt();
    }

    private ObjectNode parseInput(String json) {
        if (json == null || json.isBlank()) return JSON.createObjectNode();
        try {
            return (ObjectNode) JSON.readTree(json);
        } catch (RuntimeException e) {
            return JSON.createObjectNode();
        }
    }

    private static String shortHash(String hash) {
        return hash == null || hash.length() <= 12 ? Objects.toString(hash, "") : hash.substring(0, 12);
    }

    private record ScoredCandidate(HeronTopic topic, List<HeronTopicSource> sourceList,
                                   List<HeronTopicSignal> signalList,
                                   TopicFeatureScorer.LineResult article,
                                   TopicFeatureScorer.LineResult video) {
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
