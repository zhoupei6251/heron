package org.dromara.heron.intake.topic;

import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.HeronTopicSnapshotItem;
import org.dromara.heron.domain.HeronTopicSource;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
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
    private final TopicFrozenSourceResolver resolver = new TopicFrozenSourceResolver(sources, items, candidates);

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
