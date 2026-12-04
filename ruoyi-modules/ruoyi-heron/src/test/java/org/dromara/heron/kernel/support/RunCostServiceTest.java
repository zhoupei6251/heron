package org.dromara.heron.kernel.support;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronUsageRecord;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.persistence.mapper.HeronUsageRecordMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RunCostServiceTest {

    private final HeronUsageRecordMapper mapper = mock(HeronUsageRecordMapper.class);
    private final ProductionRunVo run = new ProductionRunVo(1L, ProductionBizType.news_explainer,
        2L, 3L, 1, "run-token", null);

    @Test
    void blocksWhenCurrentStageReachesPerShotLimit() {
        when(mapper.selectList(any())).thenReturn(List.of(record("shot-1", 1000, 1000)));
        RunCostService service = new RunCostService(mapper, config(Map.of(
            ModelPriceConfig.PRICE_IN_KEY, "1",
            ModelPriceConfig.PRICE_OUT_KEY, "1",
            ModelPriceConfig.RUN_MAX_COST_PER_SHOT_KEY, "1.5")));

        assertThatThrownBy(() -> service.enforce(run, "shot-1"))
            .isInstanceOfSatisfying(HeronBusinessException.class, e -> {
                assertThat(e.getCode()).isEqualTo(RunCostGuard.CODE);
                assertThat(e.getMessage()).contains("阶段 shot-1");
            });
    }

    @Test
    void blocksWhenRunTotalReachesLimitEvenWithoutStageConfig() {
        when(mapper.selectList(any())).thenReturn(List.of(record("shot-1", 1000, 1000)));
        RunCostService service = new RunCostService(mapper, config(Map.of(
            ModelPriceConfig.PRICE_IN_KEY, "1",
            ModelPriceConfig.PRICE_OUT_KEY, "1",
            ModelPriceConfig.RUN_MAX_COST_KEY, "1")));

        assertThatThrownBy(() -> service.enforce(run, "shot-2"))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("本次运行");
    }

    @Test
    void doesNothingWhenNoCeilingConfigured() {
        RunCostService service = new RunCostService(mapper, config(Map.of(
            ModelPriceConfig.PRICE_IN_KEY, "1",
            ModelPriceConfig.PRICE_OUT_KEY, "1")));

        assertThatCode(() -> service.enforce(run, "shot-1")).doesNotThrowAnyException();
    }

    @Test
    void ignoresStageCapWhenStageIsBlank() {
        when(mapper.selectList(any())).thenReturn(List.of(record("shot-1", 1000, 1000)));
        RunCostService service = new RunCostService(mapper, config(Map.of(
            ModelPriceConfig.PRICE_IN_KEY, "1",
            ModelPriceConfig.PRICE_OUT_KEY, "1",
            ModelPriceConfig.RUN_MAX_COST_PER_SHOT_KEY, "1.5")));

        assertThatCode(() -> service.enforce(run, " ")).doesNotThrowAnyException();
    }

    private static ModelPriceConfig config(Map<String, String> values) {
        return new ModelPriceConfig(values::get);
    }

    private static HeronUsageRecord record(String stage, long input, long output) {
        HeronUsageRecord record = new HeronUsageRecord();
        record.setStage(stage);
        record.setInputTokens(input);
        record.setOutputTokens(output);
        return record;
    }
}
