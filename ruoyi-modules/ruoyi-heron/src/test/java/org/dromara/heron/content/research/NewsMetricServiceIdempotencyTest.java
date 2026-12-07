package org.dromara.heron.content.research;

import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronNewsMetric;
import org.dromara.heron.domain.HeronVideoVersion;
import org.dromara.heron.domain.bo.NewsMetricBo;
import org.dromara.heron.domain.vo.NewsMetricVo;
import org.dromara.heron.persistence.mapper.HeronNewsMetricMapper;
import org.dromara.heron.persistence.mapper.HeronVideoVersionMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 视频指标：同窗口同来源重复采集只落一行；窗口/来源非法拒收。 */
@DisplayName("视频指标幂等采集")
class NewsMetricServiceIdempotencyTest {

    private final HeronNewsMetricMapper metrics = mock(HeronNewsMetricMapper.class);
    private final HeronVideoVersionMapper versions = mock(HeronVideoVersionMapper.class);
    private final NewsMetricServiceImpl service =
        new NewsMetricServiceImpl(metrics, versions, new HeronProductionProperties());

    private void stubVersion() {
        HeronVideoVersion version = new HeronVideoVersion();
        version.setId(1001L);
        version.setProjectId(10L);
        version.setPublishAt(LocalDateTime.of(2026, 12, 1, 20, 0));
        when(versions.selectById(1001L)).thenReturn(version);
    }

    private static NewsMetricBo bo(String window, String source) {
        return new NewsMetricBo(1001L, "douyin", 100L, new BigDecimal("0.4000"), null,
            10L, 2L, 1L, LocalDateTime.of(2026, 12, 2, 20, 0), window, source, "receipt-1");
    }

    @Test
    @DisplayName("同窗口同来源重复采集：insert 只一次，第二次返回已有记录")
    void duplicateSaveInsertsOnce() {
        stubVersion();
        HeronNewsMetric existing = new HeronNewsMetric();
        existing.setId(9L);
        existing.setVersionId(1001L);
        existing.setWindowKey("24h");
        existing.setSourceType("API");
        when(metrics.selectOne(any())).thenReturn(null).thenReturn(existing);
        when(metrics.insert(any(HeronNewsMetric.class))).thenReturn(1);

        NewsMetricVo first = service.save(bo("24h", "API"));
        NewsMetricVo second = service.save(bo("24h", "API"));

        verify(metrics, times(1)).insert(any(HeronNewsMetric.class));
        assertEquals(9L, second.getId());
        assertEquals("24h", second.getWindowKey());
        assertEquals("API", second.getSourceType());
        assertEquals("receipt-1", first.getRawRef());
    }

    @Test
    @DisplayName("不同窗口视为不同采样，各自落行")
    void differentWindowSavesAgain() {
        stubVersion();
        when(metrics.selectOne(any())).thenReturn(null);
        when(metrics.insert(any(HeronNewsMetric.class))).thenReturn(1);

        service.save(bo("24h", "API"));
        service.save(bo("72h", "API"));

        verify(metrics, times(2)).insert(any(HeronNewsMetric.class));
    }

    @Test
    @DisplayName("非法窗口或来源拒收，不入库")
    void invalidWindowOrSourceRejected() {
        stubVersion();
        assertThrows(HeronBusinessException.class, () -> service.save(bo("1h", "API")));
        assertThrows(HeronBusinessException.class, () -> service.save(bo("24h", "SCRAPE")));
        verify(metrics, times(0)).insert(any(HeronNewsMetric.class));
    }
}
