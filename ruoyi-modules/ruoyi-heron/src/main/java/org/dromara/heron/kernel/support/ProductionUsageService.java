package org.dromara.heron.kernel.support;

import cn.hutool.core.util.IdUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronUsageRecord;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.persistence.mapper.HeronUsageRecordMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 外部调用账本：同一 callId 最多完成一次，未知用量保持 null。
 */
@Slf4j
@Service
public class ProductionUsageService {

    public static final String STARTED = "started";
    public static final String SUCCEEDED = "succeeded";
    public static final String FAILED = "failed";
    public static final String UNKNOWN = "unknown";

    private static final int CALL_ID_LIMIT = 36;
    private static final int STAGE_LIMIT = 32;
    private static final int PROVIDER_LIMIT = 80;
    private static final int MODEL_LIMIT = 160;
    private static final int PROVIDER_CALL_ID_LIMIT = 160;
    private static final int ERROR_CODE_LIMIT = 64;

    private final HeronUsageRecordMapper usageMapper;

    public ProductionUsageService(HeronUsageRecordMapper usageMapper) {
        this.usageMapper = usageMapper;
    }

    /**
     * 登记一次外部调用的开始；callId 在任务+尝试内唯一。
     *
     * @return true 表示新登记成功；false 表示同一 callId 已存在（重放或并发）
     * @throws IllegalArgumentException 参数缺失或超长
     */
    public boolean start(ProductionRunVo run, String stage, String callId, String provider, String model) {
        if (run == null || blank(callId) || callId.length() > CALL_ID_LIMIT
            || blank(stage) || stage.length() > STAGE_LIMIT
            || tooLong(provider, PROVIDER_LIMIT) || tooLong(model, MODEL_LIMIT)) {
            throw new IllegalArgumentException("用量记录参数不合法");
        }
        HeronUsageRecord record = new HeronUsageRecord();
        record.setId(IdUtil.getSnowflakeNextId());
        record.setTaskId(run.taskId());
        record.setAttemptNo(run.attemptNo());
        record.setCallId(callId);
        record.setStage(stage);
        record.setProvider(provider);
        record.setModel(model);
        record.setStatus(STARTED);
        try {
            boolean started = usageMapper.insert(record) == 1;
            if (!started) {
                log.debug("用量开始登记未生效 taskId={} attempt={} callId={}", run.taskId(), run.attemptNo(), callId);
            }
            return started;
        } catch (DuplicateKeyException e) {
            log.debug("用量 callId 已存在，忽略重放 taskId={} attempt={} callId={}", run.taskId(), run.attemptNo(), callId);
            return false;
        }
    }

    /**
     * 把已开始的调用标记为成功，可空字段只在非空时覆盖。
     *
     * @return true 表示正好更新了一条仍处于 started 且任务仍在 running 的记录
     * @throws IllegalArgumentException 参数不合法
     */
    public boolean complete(ProductionRunVo run, String callId, String providerCallId,
                            Long inputTokens, Long outputTokens, long elapsedMs) {
        if (run == null || blank(callId) || elapsedMs < 0 || tooLong(providerCallId, PROVIDER_CALL_ID_LIMIT)) {
            throw new IllegalArgumentException("用量完成参数不合法");
        }
        boolean completed = usageMapper.lambda()
            .set(HeronUsageRecord::getStatus, SUCCEEDED)
            .set(providerCallId != null && !providerCallId.isBlank(),
                HeronUsageRecord::getProviderCallId, providerCallId)
            .set(inputTokens != null, HeronUsageRecord::getInputTokens, inputTokens)
            .set(outputTokens != null, HeronUsageRecord::getOutputTokens, outputTokens)
            .set(HeronUsageRecord::getElapsedMs, elapsedMs)
            .eq(HeronUsageRecord::getTaskId, run.taskId())
            .eq(HeronUsageRecord::getAttemptNo, run.attemptNo())
            .eq(HeronUsageRecord::getCallId, callId)
            .eq(HeronUsageRecord::getStatus, STARTED)
            .exists("SELECT 1 FROM heron_production_task WHERE id = {0} AND run_token = {1} "
                + "AND attempt_no = {2} AND status = 'running'",
                run.taskId(), run.runToken(), run.attemptNo())
            .updateCount() == 1;
        if (!completed) {
            log.warn("用量成功记录未落库 taskId={} attempt={} callId={} tokens={}/{}",
                run.taskId(), run.attemptNo(), callId, inputTokens, outputTokens);
        }
        return completed;
    }

    /**
     * 把已开始的调用标记为失败，并记录错误码与耗时。
     *
     * @return true 表示正好更新了一条仍处于 started 且任务仍在 running 的记录
     * @throws IllegalArgumentException 参数不合法
     */
    public boolean fail(ProductionRunVo run, String callId, String errorCode, long elapsedMs) {
        return fail(run, callId, errorCode, null, null, null, elapsedMs);
    }

    /** 模型输出失败也可能已计费，保留供应商回传的调用编号和用量。 */
    public boolean fail(ProductionRunVo run, String callId, String errorCode, String providerCallId,
                        Long inputTokens, Long outputTokens, long elapsedMs) {
        if (run == null || blank(callId) || tooLong(errorCode, ERROR_CODE_LIMIT)
            || tooLong(providerCallId, PROVIDER_CALL_ID_LIMIT)) {
            throw new IllegalArgumentException("用量失败参数不合法");
        }
        boolean failed = usageMapper.lambda()
            .set(HeronUsageRecord::getStatus, FAILED)
            .set(errorCode != null && !errorCode.isBlank(), HeronUsageRecord::getErrorCode, errorCode)
            .set(providerCallId != null && !providerCallId.isBlank(),
                HeronUsageRecord::getProviderCallId, providerCallId)
            .set(inputTokens != null, HeronUsageRecord::getInputTokens, inputTokens)
            .set(outputTokens != null, HeronUsageRecord::getOutputTokens, outputTokens)
            .set(HeronUsageRecord::getElapsedMs, Math.max(elapsedMs, 0))
            .eq(HeronUsageRecord::getTaskId, run.taskId())
            .eq(HeronUsageRecord::getAttemptNo, run.attemptNo())
            .eq(HeronUsageRecord::getCallId, callId)
            .eq(HeronUsageRecord::getStatus, STARTED)
            .exists("SELECT 1 FROM heron_production_task WHERE id = {0} AND run_token = {1} "
                + "AND attempt_no = {2} AND status = 'running'",
                run.taskId(), run.runToken(), run.attemptNo())
            .updateCount() == 1;
        if (!failed) {
            log.warn("用量失败记录未落库 taskId={} attempt={} callId={} code={}",
                run.taskId(), run.attemptNo(), callId, errorCode);
        }
        return failed;
    }

    /** 任务进入 cancelling 时，把本次尝试所有 started 调用标成用量未知，返回更新条数。 */
    public int markAttemptUnknown(ProductionRunVo run) {
        return markAttemptUnknown(run, "cancelling");
    }

    /** 流水线失败时，把本次尝试所有 started 调用标成用量未知，返回更新条数。 */
    public int markAttemptUnknownOnFailure(ProductionRunVo run) {
        return markAttemptUnknown(run, "running");
    }

    private int markAttemptUnknown(ProductionRunVo run, String taskStatus) {
        int changed = usageMapper.lambda()
            .set(HeronUsageRecord::getStatus, UNKNOWN)
            .eq(HeronUsageRecord::getTaskId, run.taskId())
            .eq(HeronUsageRecord::getAttemptNo, run.attemptNo())
            .eq(HeronUsageRecord::getStatus, STARTED)
            .exists("SELECT 1 FROM heron_production_task WHERE id = {0} AND run_token = {1} "
                + "AND attempt_no = {2} AND status = {3}",
                run.taskId(), run.runToken(), run.attemptNo(), taskStatus)
            .updateCount();
        if (changed > 0) {
            log.warn("外部调用用量转为未知 taskId={} attempt={} taskStatus={} calls={}",
                run.taskId(), run.attemptNo(), taskStatus, changed);
        }
        return changed;
    }

    /** 当前 Run 任务已登记的模型调用总数（含失败与未知），供 Run 级预算检查。 */
    public long totalCalls(long taskId) {
        return usageMapper.lambda().eq(HeronUsageRecord::getTaskId, taskId).count();
    }

    /** 本次尝试仍处于 started 的调用数：大于 0 说明外部结果可能未知。 */
    public long startedCount(long taskId, int attemptNo) {
        return usageMapper.lambda()
            .eq(HeronUsageRecord::getTaskId, taskId)
            .eq(HeronUsageRecord::getAttemptNo, attemptNo)
            .eq(HeronUsageRecord::getStatus, STARTED)
            .count();
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static boolean tooLong(String value, int limit) {
        return value != null && value.length() > limit;
    }
}
