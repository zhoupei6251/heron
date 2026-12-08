package org.dromara.heron.content.topic;

import org.dromara.heron.config.properties.TopicEngineProperties;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 快照分线限额与有界扫描：全量候选先分线评分，再各自截取配额；视频线不会被前 N 条新闻挤掉。
 * 纯 JUnit5 + Mockito，不启动 Spring 上下文、不连数据库。
 */
class TopicSnapshotServiceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private HeronTopicMapper topics;
    private HeronTopicSourceMapper sources;
    private HeronTopicSignalMapper signals;
    private HeronTopicSnapshotMapper snapshots;
    private HeronTopicSnapshotItemMapper items;
    private final TopicFeatureScorer scorer = new TopicFeatureScorer();

    @BeforeEach
    void setUp() {
        topics = mock(HeronTopicMapper.class);
        sources = mock(HeronTopicSourceMapper.class);
        signals = mock(HeronTopicSignalMapper.class);
        snapshots = mock(HeronTopicSnapshotMapper.class);
        items = mock(HeronTopicSnapshotItemMapper.class);
        when(topics.selectBatchIds(any())).thenReturn(List.of());
        when(snapshots.selectOne(any())).thenReturn(null);
        when(snapshots.insert(any(HeronTopicSnapshot.class))).thenReturn(1);
        when(items.insert(any(HeronTopicSnapshotItem.class))).thenReturn(1);
    }

    private TopicSnapshotService service(TopicEngineProperties policy) {
        return new TopicSnapshotService(topics, sources, signals, snapshots, items, scorer, policy);
    }

    private static TopicEngineProperties defaultPolicy() {
        TopicEngineProperties policy = new TopicEngineProperties();
        policy.setSnapshotArticleLimit(20);
        policy.setSnapshotVideoLimit(5);
        policy.setSnapshotScanLimit(500);
        return policy;
    }

    /** 30 条新闻候选（有热度）+ 10 条数据候选（无 HEAT/RANK/GROWTH）。 */
    private void stubPool() {
        List<HeronTopic> pool = new ArrayList<>();
        List<HeronTopicSource> allSources = new ArrayList<>();
        List<HeronTopicSignal> allSignals = new ArrayList<>();
        for (int i = 1; i <= 30; i++) {
            HeronTopic topic = topic("行业动态第" + i + "条：普通消息更新");
            pool.add(topic);
            allSources.add(source(topic.getId(), "HOT", "NewsDaily", "FETCHED"));
            allSignals.add(heat(topic.getId(), i));
        }
        for (int i = 1; i <= 10; i++) {
            HeronTopic topic = topic("数据对比第" + i + "组：价格排行与统计一览");
            pool.add(topic);
            allSources.add(source(topic.getId(), "DATASET", "OpenData", "FETCHED"));
        }
        when(topics.selectList(any())).thenReturn(pool);
        when(sources.selectList(any())).thenReturn(allSources);
        when(signals.selectList(any())).thenReturn(allSignals);
    }

    @Test
    void videoLineKeepsQuotaEvenWhenNewsDominateCombinedScore() {
        stubPool();
        TopicSnapshotService service = service(defaultPolicy());

        service.create(List.of(), 0, 1L);

        List<HeronTopicSnapshotItem> inserted = captureInsertedItems();
        long videoSelected = inserted.stream()
            .filter(item -> "SELECTED".equals(selection(item, "VIDEO"))).count();
        long articleSelected = inserted.stream()
            .filter(item -> "SELECTED".equals(selection(item, "ARTICLE"))).count();

        assertEquals(5, videoSelected, "视频线配额必须独立选满，不能被新闻候选挤出");
        assertTrue(articleSelected <= 20, "图文线不超过独立配额");
        boolean dataCandidateInVideo = inserted.stream()
            .filter(item -> "SELECTED".equals(selection(item, "VIDEO")))
            .anyMatch(item -> "DATASET".equals(explanation(item).path("sourceType").asText()));
        assertTrue(dataCandidateInVideo, "有可视化证据的数据候选应进入视频线");
    }

    @Test
    void dataCandidateHeatDimensionIsNotApplicableInSnapshot() {
        stubPool();
        service(defaultPolicy()).create(List.of(), 0, 1L);

        List<HeronTopicSnapshotItem> inserted = captureInsertedItems();
        HeronTopicSnapshotItem dataItem = inserted.stream()
            .filter(item -> "DATASET".equals(explanation(item).path("sourceType").asText()))
            .findFirst().orElseThrow();
        JsonNode videoFeatures = explanation(dataItem).path("lines").path("VIDEO").path("features");
        assertEquals("NOT_APPLICABLE", videoFeatures.path("HEAT_SIGNAL").path("status").asText());
        assertEquals("NOT_APPLICABLE", videoFeatures.path("GROWTH_SIGNAL").path("status").asText());
    }

    @Test
    void hashChangesWhenScanLimitOrQuotaChanges() {
        stubPool();
        TopicEngineProperties policyA = defaultPolicy();
        service(policyA).create(List.of(), 0, 1L);
        HeronTopicSnapshot snapshotA = capturedSnapshot();

        // 换一组 mock 与配置：scanLimit 与视频配额变化必须改变 snapshotHash。
        topics = mock(HeronTopicMapper.class);
        sources = mock(HeronTopicSourceMapper.class);
        signals = mock(HeronTopicSignalMapper.class);
        snapshots = mock(HeronTopicSnapshotMapper.class);
        items = mock(HeronTopicSnapshotItemMapper.class);
        when(topics.selectBatchIds(any())).thenReturn(List.of());
        when(snapshots.selectOne(any())).thenReturn(null);
        when(snapshots.insert(any(HeronTopicSnapshot.class))).thenReturn(1);
        when(items.insert(any(HeronTopicSnapshotItem.class))).thenReturn(1);
        stubPool();
        TopicEngineProperties policyB = defaultPolicy();
        policyB.setSnapshotScanLimit(30);
        policyB.setSnapshotVideoLimit(3);
        service(policyB).create(List.of(), 0, 1L);
        HeronTopicSnapshot snapshotB = capturedSnapshot();

        assertNotNull(snapshotA.getSnapshotHash());
        assertNotEquals(snapshotA.getSnapshotHash(), snapshotB.getSnapshotHash(),
            "scanLimit/配额变化必须覆盖进 snapshotHash");
    }

    @Test
    void manualDecisionCreatesDerivedSnapshotAndKeepsParentUntouched() {
        HeronTopicSnapshot parent = new HeronTopicSnapshot();
        parent.setId(100L);
        parent.setSnapshotHash("parent-hash");
        parent.setInputJson("{}");
        parent.setStrategyVersion("topic-v3");
        parent.setItemCount(1);
        HeronTopicSnapshotItem parentItem = new HeronTopicSnapshotItem();
        parentItem.setId(200L);
        parentItem.setSnapshotId(100L);
        parentItem.setTopicId(55L);
        parentItem.setDecision("HOLD");
        parentItem.setScore(new BigDecimal("0.40"));
        parentItem.setScoreExplanation("{}");
        when(snapshots.selectById(100L)).thenReturn(parent);
        when(items.selectList(any())).thenReturn(List.of(parentItem));

        TopicSnapshotService service = service(defaultPolicy());
        var view = service.manualDecision(100L, 55L, "VIDEO", "新角度", "人工理由", 1L);

        assertNotEquals(100L, view.snapshot().getId());
        assertTrue(view.snapshot().getInputJson().contains("\"parentSnapshotId\":100"));
        verify(snapshots, never()).updateById(any(HeronTopicSnapshot.class));
        verify(items, never()).updateById(any(HeronTopicSnapshotItem.class));
    }

    @Test
    void manualDecisionIsReplayableAndHashCoversOverrideFields() {
        HeronTopicSnapshot parent = new HeronTopicSnapshot();
        parent.setId(100L);
        parent.setSnapshotHash("parent-hash");
        parent.setInputJson("{}");
        parent.setStrategyVersion("topic-v3");
        parent.setItemCount(1);
        HeronTopicSnapshotItem parentItem = new HeronTopicSnapshotItem();
        parentItem.setId(200L);
        parentItem.setSnapshotId(100L);
        parentItem.setTopicId(55L);
        parentItem.setDecision("HOLD");
        parentItem.setScore(new BigDecimal("0.40"));
        parentItem.setScoreExplanation("{}");
        when(snapshots.selectById(100L)).thenReturn(parent);
        when(items.selectList(any())).thenReturn(List.of(parentItem));

        TopicSnapshotService service = service(defaultPolicy());
        service.manualDecision(100L, 55L, "VIDEO", "新角度", "人工理由", 1L);
        HeronTopicSnapshot first = capturedSnapshot();

        assertTrue(first.getInputJson().contains("\"topicId\":55"));
        assertTrue(first.getInputJson().contains("\"decision\":\"VIDEO\""));
        assertTrue(first.getInputJson().contains("\"angle\":\"新角度\""));
        assertTrue(first.getInputJson().contains("\"reason\":\"人工理由\""));
        assertTrue(first.getInputJson().contains("\"operatorId\":1"));
        assertEquals(cn.hutool.crypto.digest.DigestUtil.sha256Hex(first.getInputJson()), first.getSnapshotHash());

        when(snapshots.selectOne(any())).thenReturn(first);
        var replay = service.manualDecision(100L, 55L, "VIDEO", "新角度", "人工理由", 1L);

        assertEquals(first.getId(), replay.snapshot().getId());
        verify(snapshots, org.mockito.Mockito.times(1)).insert(any(HeronTopicSnapshot.class));
    }

    private List<HeronTopicSnapshotItem> captureInsertedItems() {
        org.mockito.ArgumentCaptor<HeronTopicSnapshotItem> captor =
            org.mockito.ArgumentCaptor.forClass(HeronTopicSnapshotItem.class);
        verify(items, org.mockito.Mockito.atLeastOnce()).insert(captor.capture());
        return captor.getAllValues();
    }

    private HeronTopicSnapshot capturedSnapshot() {
        org.mockito.ArgumentCaptor<HeronTopicSnapshot> captor =
            org.mockito.ArgumentCaptor.forClass(HeronTopicSnapshot.class);
        verify(snapshots).insert(captor.capture());
        return captor.getValue();
    }

    private static String selection(HeronTopicSnapshotItem item, String line) {
        String key = "ARTICLE".equals(line) ? "articleQuota" : "videoQuota";
        return explanation(item).path("selection").path(key).asText();
    }

    private static ObjectNode explanation(HeronTopicSnapshotItem item) {
        if (item.getScoreExplanation() == null || item.getScoreExplanation().isBlank()) {
            return JSON.createObjectNode();
        }
        try {
            return (ObjectNode) JSON.readTree(item.getScoreExplanation());
        } catch (RuntimeException e) {
            return JSON.createObjectNode();
        }
    }

    private static HeronTopic topic(String title) {
        HeronTopic topic = new HeronTopic();
        topic.setId(Id.next());
        topic.setCanonicalKey(TopicNormalizer.canonicalKey(title));
        topic.setTitle(title);
        topic.setStatus("ACTIVE");
        topic.setFirstSeenAt(LocalDateTime.now(ZoneOffset.UTC).minusHours(2));
        topic.setLastSeenAt(LocalDateTime.now(ZoneOffset.UTC));
        return topic;
    }

    private static HeronTopicSource source(Long topicId, String sourceType, String publisher, String bodyStatus) {
        HeronTopicSource source = new HeronTopicSource();
        source.setId(Id.next());
        source.setTopicId(topicId);
        source.setSourceType(sourceType);
        source.setSourceItemId(sourceType + "-" + source.getId());
        source.setPublisher(publisher);
        source.setBodyStatus(bodyStatus);
        source.setPublishedAt(LocalDateTime.now(ZoneOffset.UTC).minusHours(2));
        return source;
    }

    private static HeronTopicSignal heat(Long topicId, int index) {
        HeronTopicSignal signal = new HeronTopicSignal();
        signal.setId(Id.next());
        signal.setTopicId(topicId);
        signal.setSignalType("HEAT");
        signal.setRawValue(new BigDecimal("90"));
        signal.setNormalizedValue(new BigDecimal("0.90"));
        signal.setObservedAt(LocalDateTime.now(ZoneOffset.UTC));
        return signal;
    }

    private static final class Id {
        private static long next = 0;

        static long next() {
            return ++next;
        }
    }
}
