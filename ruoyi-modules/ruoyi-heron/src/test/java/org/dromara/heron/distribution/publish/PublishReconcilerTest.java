package org.dromara.heron.distribution.publish;

import org.dromara.heron.domain.HeronNewsPublishAttempt;
import org.dromara.heron.persistence.mapper.HeronNewsPublishAttemptMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PublishReconcilerTest {

    @Test
    void scansOnlyStaleActiveAttemptsAndNeverMutatesThem() {
        HeronNewsPublishAttemptMapper mapper = mock(HeronNewsPublishAttemptMapper.class);
        HeronNewsPublishAttempt attempt = new HeronNewsPublishAttempt();
        attempt.setId(1L);
        attempt.setStatus("submitted");
        when(mapper.staleActive(any())).thenReturn(List.of(attempt));

        PublishReconciler reconciler = new PublishReconciler(mapper, null, 24);
        LocalDateTime before = LocalDateTime.now().minusHours(24);
        assertEquals(1, reconciler.scan());

        ArgumentCaptor<LocalDateTime> cutoff = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(mapper).staleActive(cutoff.capture());
        assertEquals(true, cutoff.getValue().isBefore(before.plusMinutes(1)));
        verify(mapper, org.mockito.Mockito.never()).transition(
            org.mockito.ArgumentMatchers.anyLong(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void emptyScanReturnsZero() {
        HeronNewsPublishAttemptMapper mapper = mock(HeronNewsPublishAttemptMapper.class);
        when(mapper.staleActive(any())).thenReturn(List.of());
        assertEquals(0, new PublishReconciler(mapper, null, 24).scan());
    }
}
