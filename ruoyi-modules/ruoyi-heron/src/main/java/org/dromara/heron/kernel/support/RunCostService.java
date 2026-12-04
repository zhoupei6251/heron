package org.dromara.heron.kernel.support;

import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronUsageRecord;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.persistence.mapper.HeronUsageRecordMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;

/**
 * 模型调用前的费用闸：先查本次 run 的账，再放行下一次调用。
 *
 * <p>阶段边界只能拦住“下一阶段”，拦不住同一阶段内连续加镜；把闸放在
 * {@link OpenAiModelClient} 每次调用之前，才能对单镜/单阶段的累计花费生效。
 * 上限或单价没配时不查库，保持“闸默认不开”的部署语义。
 */
@Service
public class RunCostService {

    private final HeronUsageRecordMapper usageMapper;
    private final ModelPriceConfig prices;

    public RunCostService(HeronUsageRecordMapper usageMapper, ModelPriceConfig prices) {
        this.usageMapper = usageMapper;
        this.prices = prices;
    }

    /**
     * 在模型调用前检查 run 总上限与当前阶段/镜头上限。
     *
     * @param run   当前执行上下文
     * @param stage 当前调用所属阶段；空值只检查 run 总上限
     * @throws HeronBusinessException 409 {@link RunCostGuard#CODE}，消息带累计金额与上限
     */
    public void enforce(ProductionRunVo run, String stage) {
        if (run == null) {
            return;
        }
        BigDecimal maxRun = prices.maxCost();
        BigDecimal maxShot = prices.maxCostPerShot();
        if (maxRun == null && maxShot == null) {
            return;
        }
        ModelPrice price = prices.price();
        if (!price.priced()) {
            return;
        }
        List<HeronUsageRecord> records = usageMapper.selectList(QueryBuilder.lambda(HeronUsageRecord.class)
            .eq(HeronUsageRecord::getTaskId, run.taskId())
            .eq(HeronUsageRecord::getAttemptNo, run.attemptNo())
            .build());
        long input = 0;
        long output = 0;
        long stageInput = 0;
        long stageOutput = 0;
        for (HeronUsageRecord record : records == null ? List.<HeronUsageRecord>of() : records) {
            long in = record.getInputTokens() == null ? 0 : record.getInputTokens();
            long out = record.getOutputTokens() == null ? 0 : record.getOutputTokens();
            input += in;
            output += out;
            if (stage != null && !stage.isBlank() && stage.equals(record.getStage())) {
                stageInput += in;
                stageOutput += out;
            }
        }
        String runBreach = RunCostGuard.breach(input, output, price, maxRun);
        if (runBreach != null) {
            throw new HeronBusinessException(409, RunCostGuard.CODE, runBreach);
        }
        if (maxShot != null && stage != null && !stage.isBlank()) {
            String shotBreach = RunCostGuard.breach(stageInput, stageOutput, price, maxShot,
                "阶段 " + stage + " ");
            if (shotBreach != null) {
                throw new HeronBusinessException(409, RunCostGuard.CODE, shotBreach);
            }
        }
    }
}
