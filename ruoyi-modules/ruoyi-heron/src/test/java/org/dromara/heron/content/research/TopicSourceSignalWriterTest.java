package org.dromara.heron.content.research;

import org.dromara.heron.domain.HeronTopicSignal;
import org.dromara.heron.domain.HeronTopicSource;
import org.dromara.heron.persistence.mapper.HeronTopicSignalMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSourceMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class TopicSourceSignalWriterTest {

    private static final LocalDateTime FIXED = LocalDateTime.of(2026, 12, 7, 1, 2, 3);

    private final HeronTopicSourceMapper sourceMapper = mock(HeronTopicSourceMapper.class);
    private final HeronTopicSignalMapper signalMapper = mock(HeronTopicSignalMapper.class);
    private final TopicSourceSignalWriter writer = new TopicSourceSignalWriter(sourceMapper, signalMapper);

    private ResearchOutcome outcome;

    @BeforeEach
    void setUp() {
        ArticleResearchPackage.DataEntry data = new ArticleResearchPackage.DataEntry(
            "sina-gold-xau", "2026-12-07T00:00:00Z", "daily", "USD/oz", "xau_usd", "digest-1",
            "limit=30", "{}");
        ArticleResearchPackage pkg = ArticleResearchPackage.dataset(
            ResearchRef.dataset("sina-gold-xau", "daily"), "黄金周报", data, List.of(), FIXED);
        TopicSourceDraft source = new TopicSourceDraft(SourceType.DATASET, "sina-gold-xau", "黄金周报",
            "https://example.com/gold", "黄金", null, null, ArticleResearchPackage.BODY_UNKNOWN, null);
        SignalDraft signal = new SignalDraft("DATA", "xau_usd", "USD/oz", "daily", null, "dataset/1", "{}");
        outcome = new ResearchOutcome(pkg, source, List.of(signal));
    }

    @Test
    void firstRecordInsertsSourceAndSignal() {
        when(sourceMapper.selectOne(any())).thenReturn(null);
        when(signalMapper.selectOne(any())).thenReturn(null);
        when(sourceMapper.insert(any(HeronTopicSource.class))).thenAnswer(invocation -> {
            HeronTopicSource source = invocation.getArgument(0);
            source.setId(5L);
            return 1;
        });

        long sourceId = writer.record(100L, outcome, 7L);
        assertTrue(sourceId > 0);

        ArgumentCaptor<HeronTopicSource> sourceCaptor = ArgumentCaptor.forClass(HeronTopicSource.class);
        verify(sourceMapper).insert(sourceCaptor.capture());
        assertEquals(SourceType.DATASET, sourceCaptor.getValue().getSourceType());
        assertEquals("sina-gold-xau", sourceCaptor.getValue().getSourceItemId());

        ArgumentCaptor<HeronTopicSignal> signalCaptor = ArgumentCaptor.forClass(HeronTopicSignal.class);
        verify(signalMapper).insert(signalCaptor.capture());
        assertEquals("DATA", signalCaptor.getValue().getSignalType());
        assertEquals("xau_usd", signalCaptor.getValue().getMetricKey());
        assertNull(signalCaptor.getValue().getRawValue());
    }

    @Test
    void repeatedRecordDoesNotDuplicateSourceOrSignal() {
        HeronTopicSource existing = new HeronTopicSource();
        existing.setId(5L);
        when(sourceMapper.selectOne(any())).thenReturn(existing);
        when(signalMapper.selectOne(any())).thenReturn(new HeronTopicSignal());

        writer.record(100L, outcome, 7L);
        writer.record(100L, outcome, 7L);

        verify(sourceMapper, never()).insert(any(HeronTopicSource.class));
        verify(sourceMapper, times(2)).updateById(any(HeronTopicSource.class));
        verify(signalMapper, never()).insert(any(HeronTopicSignal.class));
    }
}
