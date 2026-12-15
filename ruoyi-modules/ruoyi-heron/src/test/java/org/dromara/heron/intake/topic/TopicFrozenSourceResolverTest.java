package org.dromara.heron.intake.topic;

import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.HeronTopicSignal;
import org.dromara.heron.domain.HeronTopicSnapshotItem;
import org.dromara.heron.domain.HeronTopicSource;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSignalMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSnapshotItemMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSourceMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 来源号只按同一条旧候选的 URL 精确回填，不能把别的来源选择器套过来。 */
class TopicFrozenSourceResolverTest {

    private final HeronTopicSourceMapper sources = mock(HeronTopicSourceMapper.class);
    private final HeronTopicSnapshotItemMapper items = mock(HeronTopicSnapshotItemMapper.class);
    private final HeronNewsCandidateMapper candidates = mock(HeronNewsCandidateMapper.class);
    private final HeronTopicSignalMapper signals = mock(HeronTopicSignalMapper.class);
    private final TopicFrozenSourceResolver resolver = new TopicFrozenSourceResolver(sources, items, candidates, signals);

    @Test
    void sourceIdComesFromMatchingEvidenceUrl() {
        HeronTopicSource row = source("https://news.example.com/a", 9L);
        when(sources.selectList(any())).thenReturn(List.of(row));
        when(candidates.selectById(9L)).thenReturn(candidate(
            "{\"items\":[{\"sourceId\":3,\"sourceUrl\":\"https://news.example.com/a\"},"
                + "{\"sourceId\":4,\"sourceUrl\":\"https://news.example.com/b\"}]}"));

        var refs = resolver.refs(1L, null);

        assertThat(refs).hasSize(1);
        assertThat(refs.getFirst().sourceId()).isEqualTo(3L);
        assertThat(refs.getFirst().url()).isEqualTo("https://news.example.com/a");
    }

    @Test
    void noSourceIdWhenEvidenceUrlDoesNotMatch() {
        when(sources.selectList(any())).thenReturn(List.of(source("https://news.example.com/c", 9L)));
        when(candidates.selectById(9L)).thenReturn(candidate(
            "{\"items\":[{\"sourceId\":3,\"sourceUrl\":\"https://news.example.com/a\"}]}"));

        assertThat(resolver.refs(1L, null).getFirst().sourceId()).isNull();
    }

    @Test
    void topicOnlySourceStaysWithoutSourceId() {
        when(sources.selectList(any())).thenReturn(List.of(source("https://news.example.com/a", null)));

        assertThat(resolver.refs(1L, null).getFirst().sourceId()).isNull();
    }

    @Test
    void sandboxAdmissionNeedsSourceUrlAndIdBothFrozenInTheSnapshot() {
        var row = source("https://news.example.com/a", 9L);
        when(sources.selectList(any())).thenReturn(List.of(row));
        when(candidates.selectById(9L)).thenReturn(candidate(
            "{\"items\":[{\"sourceId\":3,\"sourceUrl\":\"https://news.example.com/a\"}]}"));
        when(items.selectById(5L)).thenReturn(item(
            "{\"sources\":[{\"sourceItemId\":\"item-1\"}]}"));

        assertThat(resolver.matchesFrozenSource(1L, 5L, 3L, "https://news.example.com/a")).isTrue();
        assertThat(resolver.matchesFrozenSource(1L, 5L, 4L, "https://news.example.com/a")).isFalse();
        assertThat(resolver.matchesFrozenSource(1L, 5L, 3L, "https://news.example.com/b")).isFalse();
        assertThat(resolver.matchesFrozenSource(1L, null, 3L, "https://news.example.com/a")).isFalse();
        assertThat(resolver.matchesFrozenSource(1L, 5L, 0L, "https://news.example.com/a")).isFalse();
    }

    @Test
    void firstOfTypeFindsEvidenceSourceWithoutUrl() {
        HeronTopicSource row = source(null, null);
        row.setSourceType("dataset");
        row.setSourceItemId("fx_usd_cny");
        when(sources.selectList(any())).thenReturn(List.of(row));

        var ref = resolver.firstOfType(1L, null, "dataset");

        assertThat(ref).isNotNull();
        assertThat(ref.sourceType()).isEqualTo("dataset");
        assertThat(ref.sourceItemId()).isEqualTo("fx_usd_cny");
        assertThat(resolver.firstHttps(1L, null)).isNull();
    }

    /**
     * 冻结边界失败关闭：给了快照却解析不出冻结来源时返回空，不回退到主题最新来源——
     * 否则今天冻结的选题会被悄悄换成另一份证据。
     */
    @Test
    void frozenSnapshotWithoutParsableSourcesFailsClosed() {
        HeronTopicSource row = source("https://news.example.com/a", null);
        when(sources.selectList(any())).thenReturn(List.of(row));
        // 快照存在，但解释里没有 sources 块
        when(items.selectById(5L)).thenReturn(item("{\"title\":\"某选题\"}"));

        assertThat(resolver.refs(1L, 5L)).isEmpty();
        assertThat(resolver.firstHttps(1L, 5L)).isNull();
        assertThat(resolver.firstOfType(1L, 5L, "news")).isNull();
    }

    /** 快照为空 ID 的历史链路仍允许不限来源，兼容旧数据。 */
    @Test
    void nullSnapshotItemIdKeepsLegacyFallback() {
        when(sources.selectList(any())).thenReturn(List.of(source("https://news.example.com/a", null)));

        assertThat(resolver.refs(1L, null)).hasSize(1);
    }

    /** 有快照时只认快照里钉住的 KNOWLEDGE 信号，不回退到该来源最新信号。 */
    @Test
    void knowledgeSelectionUsesFrozenSignalIdFromSnapshot() {
        HeronTopicSource row = source(null, null);
        row.setSourceType("knowledge_pack");
        row.setSourceItemId("sleep-pack");
        when(sources.selectOne(any())).thenReturn(row);
        when(items.selectById(5L)).thenReturn(item(
            "{\"signals\":[{\"id\":\"7\",\"type\":\"KNOWLEDGE\"}]}"));
        HeronTopicSignal frozen = signal("{\"entries\":[\"e-frozen\"]}", "KNOWLEDGE");
        frozen.setTopicSourceId(1L);
        when(signals.selectById(7L)).thenReturn(frozen);

        assertThat(resolver.knowledgeSelection(1L, 5L, "sleep-pack").entryIds()).containsExactly("e-frozen");
    }

    /** 知识包选定条目冻结在 KNOWLEDGE 信号的 metadata 里，两种写法都要能读回。 */
    @Test
    void knowledgeEntriesReadFromFrozenSignalMetadata() {
        HeronTopicSource row = source(null, null);
        row.setSourceType("knowledge_pack");
        row.setSourceItemId("sleep-pack");
        when(sources.selectOne(any())).thenReturn(row);
        when(signals.selectOne(any())).thenReturn(signal("{\"entries\":\"e1,e2\"}", "KNOWLEDGE"));

        assertThat(resolver.knowledgeSelection(1L, "sleep-pack").entryIds()).containsExactly("e1", "e2");

        when(signals.selectOne(any())).thenReturn(signal("{\"entries\":[\"e3\",\"e1\"]}", "KNOWLEDGE"));
        assertThat(resolver.knowledgeSelection(1L, "sleep-pack").entryIds()).containsExactly("e3", "e1");
    }

    @Test
    void knowledgeEntriesMissingOrUnreadableYieldEmpty() {
        when(sources.selectOne(any())).thenReturn(null);
        assertThat(resolver.knowledgeSelection(1L, "sleep-pack").entryIds()).isEmpty();

        HeronTopicSource row = source(null, null);
        row.setSourceType("knowledge_pack");
        row.setSourceItemId("sleep-pack");
        when(sources.selectOne(any())).thenReturn(row);
        when(signals.selectOne(any())).thenReturn(null);
        assertThat(resolver.knowledgeSelection(1L, "sleep-pack").entryIds()).isEmpty();

        when(signals.selectOne(any())).thenReturn(signal("{不是 JSON", "KNOWLEDGE"));
        assertThat(resolver.knowledgeSelection(1L, "sleep-pack").entryIds()).isEmpty();
        assertThat(resolver.knowledgeSelection(1L, "  ").entryIds()).isEmpty();
    }

    private static HeronTopicSignal signal(String metadata, String type) {
        var signal = new HeronTopicSignal();
        signal.setId(7L);
        signal.setSignalType(type);
        signal.setMetadataJson(metadata);
        return signal;
    }

    private static HeronTopicSnapshotItem item(String explanation) {
        var item = new HeronTopicSnapshotItem();
        item.setId(5L);
        item.setScoreExplanation(explanation);
        return item;
    }

    private static HeronTopicSource source(String url, Long candidateId) {
        HeronTopicSource row = new HeronTopicSource();
        row.setId(1L);
        row.setTopicId(1L);
        row.setSourceItemId("item-1");
        row.setSourceType("NEWS");
        row.setUrl(url);
        row.setPublisher("示例媒体");
        row.setLegacyCandidateId(candidateId);
        return row;
    }

    private static HeronNewsCandidate candidate(String evidence) {
        HeronNewsCandidate candidate = new HeronNewsCandidate();
        candidate.setId(9L);
        candidate.setEvidence(evidence);
        return candidate;
    }
}
