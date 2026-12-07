package org.dromara.heron.content.strategy;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronStrategyObservation;
import org.dromara.heron.persistence.mapper.HeronStrategyObservationMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 策略观察：确定性统计落账，小样本只标观察，分组键唯一 upsert。 */
@DisplayName("策略观察：统计落账与样本分级")
class StrategyObservationServiceTest {

    private final HeronStrategyObservationMapper mapper = mock(HeronStrategyObservationMapper.class);
    private final StrategyObservationService service = new StrategyObservationService(mapper);

    @Test
    @DisplayName("3 条样本：LOW 且 OBSERVATION_ONLY，不写因果结论")
    void smallSampleObservationOnly() {
        HeronStrategyObservation row = service.record("news", "hookType", "数字反差", "24h",
            List.of(10.0, 20.0, 30.0), 3, "{}", 7L);

        assertEquals(3, row.getSampleSize());
        assertEquals(MetricDistribution.CONFIDENCE_LOW, row.getConfidenceLevel());
        assertEquals(MetricDistribution.SCOPE_OBSERVATION_ONLY, row.getScope());
        verify(mapper).insert(any(HeronStrategyObservation.class));
    }

    @Test
    @DisplayName("30 条样本：MEDIUM 且 DESCRIPTIVE")
    void sufficientSampleDescriptive() {
        List<Double> values = new ArrayList<>();
        for (int i = 1; i <= 30; i++) {
            values.add((double) i);
        }
        HeronStrategyObservation row = service.record("news", "routeKey", "vibe_video:news", "72h",
            values, 30, "{}", 7L);

        assertEquals(30, row.getSampleSize());
        assertEquals(MetricDistribution.CONFIDENCE_MEDIUM, row.getConfidenceLevel());
        assertEquals(MetricDistribution.SCOPE_DESCRIPTIVE, row.getScope());
    }

    @Test
    @DisplayName("同分组窗口二次记录走更新，不重复插入")
    void upsertDoesNotDuplicate() {
        HeronStrategyObservation existing = new HeronStrategyObservation();
        existing.setId(1L);
        existing.setLine("news");
        existing.setDimension("hookType");
        existing.setBucketValue("数字反差");
        existing.setWindowKey("24h");
        when(mapper.selectOne(any())).thenReturn(existing);

        service.record("news", "hookType", "数字反差", "24h", List.of(1.0, 2.0), 2, "{}", 7L);

        verify(mapper, never()).insert(any(HeronStrategyObservation.class));
        verify(mapper).updateById(any(HeronStrategyObservation.class));
    }

    @Test
    @DisplayName("非法业务线/维度/分组/窗口拒收")
    void invalidInputRejected() {
        assertThrows(HeronBusinessException.class,
            () -> service.record("video", "hookType", "x", "24h", List.of(), 0, null, 7L));
        assertThrows(HeronBusinessException.class,
            () -> service.record("news", "template", "x", "24h", List.of(), 0, null, 7L));
        assertThrows(HeronBusinessException.class,
            () -> service.record("news", "hookType", " ", "24h", List.of(), 0, null, 7L));
        assertThrows(HeronBusinessException.class,
            () -> service.record("news", "hookType", "x", "1h", List.of(), 0, null, 7L));
        verify(mapper, never()).insert(any(HeronStrategyObservation.class));
    }

    @Test
    @DisplayName("读侧列表委托 mapper")
    void listDelegatesToMapper() {
        when(mapper.selectList(any())).thenReturn(List.of());
        assertEquals(0, service.list("news", "hookType").size());
        verify(mapper).selectList(any());
    }
}
