package org.dromara.heron.kernel.execution;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.HeronTaskAttempt;
import org.dromara.heron.domain.enums.AttemptStatus;
import org.dromara.heron.domain.enums.RunTaskStatus;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.api.contract.RunPlan;
import org.dromara.heron.kernel.observability.RunMetrics;
import org.dromara.heron.kernel.run.RunPlanRegistry;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronRunTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTaskAttemptMapper;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 子任务租约与状态写回：自 {@link RunTaskServiceImpl} 原样拆出。
 *
 * <p>关键不变量不变：领取必须命中 {@code queued/ready + 无租约} 的 CAS；
 * 成功、失败、取消写回必须同时匹配 taskId 与 leaseToken。事务由门面开启。
 */
@Slf4j
final class RunTaskLeases {
    private static final int LEASE_SECONDS = 60;

    private final HeronRunTaskMapper runTasks;
    private final HeronTaskAttemptMapper attempts;
    private final HeronProductionTaskMapper productions;
    private final RunPlanRegistry plans;
    private final RunTaskEvents events;
    private final RunTaskDependencies dependencies;

    /** 指标是旁路观测，不应阻断执行；单测不注入时保持 null。 */
    private RunMetrics metrics;

    RunTaskLeases(HeronRunTaskMapper runTasks, HeronTaskAttemptMapper attempts,
                  HeronProductionTaskMapper productions, RunPlanRegistry plans,
                  RunTaskEvents events, RunTaskDependencies dependencies) {
        this.runTasks = runTasks;
        this.attempts = attempts;
        this.productions = productions;
        this.plans = plans;
        this.events = events;
        this.dependencies = dependencies;
    }

    void metrics(RunMetrics metrics) {
        this.metrics = metrics;
    }

    HeronRunTask nextReady(long runId) {
        List<HeronRunTask> tasks = runTasks.selectByRun(runId);
        if (tasks.isEmpty()) {
            return null;
        }
        HeronProductionTask run = productions.selectById(runId);
        // 未冻结图（旧单节点 / 首版无 graph_version 的 Run）保持历史语义：只按依赖表判定。
        RunPlan plan = run != null && run.getGraphVersion() != null ? plans.plan(run) : null;
        Map<String, HeronRunTask> byNodeKey = new HashMap<>();
        for (HeronRunTask task : tasks) {
            byNodeKey.put(task.getNodeKey(), task);
        }
        Set<Long> succeeded = new HashSet<>();
        for (HeronRunTask task : tasks) {
            if (RunTaskStatus.succeeded.name().equals(task.getStatus())) {
                succeeded.add(task.getId());
            }
        }
        Map<Long, List<Long>> dependsOn = dependencies.dependencyMap(runId);
        for (HeronRunTask task : tasks) {
            String status = task.getStatus();
            if (!RunTaskStatus.queued.name().equals(status) && !RunTaskStatus.ready.name().equals(status)) {
                continue;
            }
            List<Long> upstream = plan == null
                ? dependsOn.getOrDefault(task.getId(), List.of())
                : dependencies.requiredUpstream(runId, plan, task, byNodeKey, dependsOn);
            if (succeeded.containsAll(upstream)) {
                return task;
            }
        }
        return null;
    }

    void recoverStale(long runId, String runToken) {
        LocalDateTime now = LocalDateTime.now();
        for (HeronRunTask task : runTasks.selectByRun(runId)) {
            if (!RunTaskStatus.running.name().equals(task.getStatus())
                || Objects.equals(task.getLeaseToken(), runToken)) {
                continue;
            }
            int affected = runTasks.lambda()
                .set(HeronRunTask::getStatus, RunTaskStatus.queued.name())
                .set(HeronRunTask::getLeaseToken, null)
                .set(HeronRunTask::getLeaseUntil, null)
                .set(HeronRunTask::getHeartbeatAt, null)
                .set(HeronRunTask::getWorkerId, null)
                .set(HeronRunTask::getUpdateTime, now)
                .eq(HeronRunTask::getId, task.getId())
                .eq(HeronRunTask::getStatus, RunTaskStatus.running.name())
                .eq(HeronRunTask::getLeaseToken, task.getLeaseToken())
                .updateCount();
            if (affected == 1) {
                finishAttempt(task, task.getLeaseToken(), AttemptStatus.interrupted, null, null,
                    "租约过期，重新排队", now);
                events.record(runId, task.getId(), "task_requeued", "{\"reason\":\"lease_expired\"}");
                log.warn("回收失联阶段节点 runId={} taskId={} node={}", runId, task.getId(), task.getNodeKey());
            }
        }
    }

    HeronRunTask startAttempt(long runTaskId, ProductionRunVo run, String workerId) {
        HeronRunTask task = runTasks.lockById(runTaskId);
        if (task == null) {
            return null;
        }
        if (!RunTaskStatus.queued.name().equals(task.getStatus())
            && !RunTaskStatus.ready.name().equals(task.getStatus())) {
            log.info("阶段节点状态不可领取 runId={} taskId={} status={}", run.taskId(), task.getId(), task.getStatus());
            return null;
        }
        String input;
        try {
            input = dependencies.resolveInputs(task);
        } catch (HeronBusinessException e) {
            log.warn("阶段节点缺少直接上游输出 runId={} taskId={} code={}", task.getRunId(), task.getId(), e.getCode());
            return null;
        }
        String inputHash = input == null ? task.getInputHash() : DigestUtil.sha256Hex(input);
        LocalDateTime now = LocalDateTime.now();
        int attemptNo = (task.getAttemptCount() == null ? 0 : task.getAttemptCount()) + 1;
        // CAS：状态、租约和尝试数必须与读取时一致；两个已读到 ready 的 Worker 只有一个能创建 Attempt。
        int affected = runTasks.lambda()
            .set(HeronRunTask::getStatus, RunTaskStatus.running.name())
            .set(HeronRunTask::getAttemptCount, attemptNo)
            .set(HeronRunTask::getInputSnapshot, input == null ? task.getInputSnapshot() : input)
            .set(HeronRunTask::getInputHash, inputHash)
            .set(HeronRunTask::getLeaseToken, run.runToken())
            .set(HeronRunTask::getLeaseUntil, now.plusSeconds(LEASE_SECONDS))
            .set(HeronRunTask::getHeartbeatAt, now)
            .set(HeronRunTask::getWorkerId, workerId)
            .set(HeronRunTask::getStartedAt, task.getStartedAt() == null ? now : task.getStartedAt())
            .set(HeronRunTask::getFinishedAt, null)
            .set(HeronRunTask::getErrorCode, null)
            .set(HeronRunTask::getErrorReason, null)
            .set(HeronRunTask::getUpdateTime, now)
            .eq(HeronRunTask::getId, runTaskId)
            .eq(HeronRunTask::getStatus, task.getStatus())
            .eq(HeronRunTask::getAttemptCount, task.getAttemptCount() == null ? 0 : task.getAttemptCount())
            .isNull(HeronRunTask::getLeaseToken)
            .updateCount();
        if (affected != 1) {
            log.info("阶段节点领取冲突，已被其他 Worker 领取 runId={} taskId={}", task.getRunId(), task.getId());
            if (metrics != null) metrics.taskLeaseConflict(task.getNodeKey());
            return null;
        }
        HeronTaskAttempt attempt = new HeronTaskAttempt();
        attempt.setId(IdUtil.getSnowflakeNextId());
        attempt.setRunId(task.getRunId());
        attempt.setTaskId(task.getId());
        attempt.setAttemptNo(attemptNo);
        attempt.setLeaseToken(run.runToken());
        attempt.setExecutorType(task.getExecutorType());
        attempt.setExecutorKey(task.getExecutorKey());
        attempt.setInputHash(inputHash);
        attempt.setStatus(AttemptStatus.running.name());
        attempt.setStartedAt(now);
        attempts.insert(attempt);
        events.record(task.getRunId(), task.getId(), "task_started", "{\"attemptNo\":" + attemptNo + "}");
        return runTasks.selectById(runTaskId);
    }

    boolean heartbeat(HeronRunTask task) {
        if (task == null || task.getLeaseToken() == null) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now();
        int affected = runTasks.lambda()
            .set(HeronRunTask::getLeaseUntil, now.plusSeconds(LEASE_SECONDS))
            .set(HeronRunTask::getHeartbeatAt, now)
            .set(HeronRunTask::getUpdateTime, now)
            .eq(HeronRunTask::getId, task.getId())
            .eq(HeronRunTask::getLeaseToken, task.getLeaseToken())
            .eq(HeronRunTask::getStatus, RunTaskStatus.running.name())
            .updateCount();
        return affected == 1;
    }

    boolean succeed(HeronRunTask task, ProductionResultVo result, long versionId) {
        String output = result == null ? null
            : (result.stateJson() != null ? result.stateJson() : result.resultJson());
        String outputHash = output == null ? null : DigestUtil.sha256Hex(output);
        LocalDateTime now = LocalDateTime.now();
        int affected = runTasks.lambda()
            .set(HeronRunTask::getStatus, RunTaskStatus.succeeded.name())
            .set(HeronRunTask::getOutputSnapshot, output)
            .set(HeronRunTask::getOutputHash, outputHash)
            .set(HeronRunTask::getFinishedAt, now)
            .set(HeronRunTask::getLeaseToken, null)
            .set(HeronRunTask::getLeaseUntil, null)
            .set(HeronRunTask::getErrorCode, null)
            .set(HeronRunTask::getErrorReason, null)
            .set(HeronRunTask::getUpdateTime, now)
            .eq(HeronRunTask::getId, task.getId())
            .eq(HeronRunTask::getLeaseToken, task.getLeaseToken())
            .eq(HeronRunTask::getStatus, RunTaskStatus.running.name())
            .updateCount();
        if (affected != 1) {
            log.warn("阶段节点成功写回被拒：租约已失效 runId={} taskId={}", task.getRunId(), task.getId());
            return false;
        }
        finishAttempt(task, task.getLeaseToken(), AttemptStatus.succeeded, outputHash, null, null, now);
        unlockDependents(task);
        events.record(task.getRunId(), task.getId(), "task_succeeded", "{\"versionId\":" + versionId + "}");
        return true;
    }

    /** 上游成功后，把依赖已全部满足的下游置 ready；真正的依赖校验仍在 nextReady 里。 */
    private void unlockDependents(HeronRunTask task) {
        List<HeronRunTask> tasks = runTasks.selectByRun(task.getRunId());
        Set<Long> succeeded = new HashSet<>();
        for (HeronRunTask item : tasks) {
            if (RunTaskStatus.succeeded.name().equals(item.getStatus())) {
                succeeded.add(item.getId());
            }
        }
        Map<Long, List<Long>> dependsOn = dependencies.dependencyMap(task.getRunId());
        for (HeronRunTask item : tasks) {
            if (!RunTaskStatus.queued.name().equals(item.getStatus())) {
                continue;
            }
            if (succeeded.containsAll(dependsOn.getOrDefault(item.getId(), List.of()))) {
                runTasks.lambda()
                    .set(HeronRunTask::getStatus, RunTaskStatus.ready.name())
                    .set(HeronRunTask::getUpdateTime, LocalDateTime.now())
                    .eq(HeronRunTask::getId, item.getId())
                    .eq(HeronRunTask::getStatus, RunTaskStatus.queued.name())
                    .update();
            }
        }
    }

    boolean fail(HeronRunTask task, String code, String reason) {
        LocalDateTime now = LocalDateTime.now();
        int affected = runTasks.lambda()
            .set(HeronRunTask::getStatus, RunTaskStatus.failed.name())
            .set(HeronRunTask::getErrorCode, RunTaskSupport.truncate(code, 64))
            .set(HeronRunTask::getErrorReason, RunTaskSupport.truncate(reason, 2000))
            .set(HeronRunTask::getFinishedAt, now)
            .set(HeronRunTask::getLeaseToken, null)
            .set(HeronRunTask::getLeaseUntil, null)
            .set(HeronRunTask::getUpdateTime, now)
            .eq(HeronRunTask::getId, task.getId())
            .eq(HeronRunTask::getLeaseToken, task.getLeaseToken())
            .eq(HeronRunTask::getStatus, RunTaskStatus.running.name())
            .updateCount();
        if (affected != 1) {
            log.warn("阶段节点失败写回被拒：租约已失效 runId={} taskId={}", task.getRunId(), task.getId());
            return false;
        }
        finishAttempt(task, task.getLeaseToken(), AttemptStatus.failed, null,
            RunTaskSupport.truncate(code, 64), RunTaskSupport.truncate(reason, 2000), now);
        blockDownstream(task);
        events.record(task.getRunId(), task.getId(), "task_failed",
            "{\"errorCode\":\"" + RunTaskSupport.truncate(code, 64) + "\"}");
        return true;
    }

    /** 失败节点的所有下游置 blocked；重试时再由 retry 放回 queued。 */
    private void blockDownstream(HeronRunTask task) {
        for (Long id : dependencies.downstream(task.getRunId(), task.getId())) {
            runTasks.lambda()
                .set(HeronRunTask::getStatus, RunTaskStatus.blocked.name())
                .set(HeronRunTask::getUpdateTime, LocalDateTime.now())
                .eq(HeronRunTask::getId, id)
                .in(HeronRunTask::getStatus, RunTaskStatus.queued.name(), RunTaskStatus.ready.name())
                .update();
        }
    }

    boolean cancelled(HeronRunTask task) {
        LocalDateTime now = LocalDateTime.now();
        int affected = runTasks.lambda()
            .set(HeronRunTask::getStatus, RunTaskStatus.cancelled.name())
            .set(HeronRunTask::getFinishedAt, now)
            .set(HeronRunTask::getLeaseToken, null)
            .set(HeronRunTask::getLeaseUntil, null)
            .set(HeronRunTask::getUpdateTime, now)
            .eq(HeronRunTask::getId, task.getId())
            .eq(HeronRunTask::getLeaseToken, task.getLeaseToken())
            .eq(HeronRunTask::getStatus, RunTaskStatus.running.name())
            .updateCount();
        if (affected != 1) {
            log.warn("阶段节点取消写回被拒：租约已失效 runId={} taskId={}", task.getRunId(), task.getId());
            return false;
        }
        finishAttempt(task, task.getLeaseToken(), AttemptStatus.interrupted, null, null, "执行权失效", now);
        events.record(task.getRunId(), task.getId(), "task_cancelled", null);
        return true;
    }

    void finishAttempt(HeronRunTask task, String leaseToken, AttemptStatus status, String outputHash,
                       String errorCode, String errorReason, LocalDateTime now) {
        HeronTaskAttempt attempt = attempts.byLease(task.getId(), leaseToken);
        if (attempt == null) {
            log.debug("未找到匹配租约的 Attempt，跳过写回 taskId={} lease={}", task.getId(), leaseToken);
            return;
        }
        Long elapsed = attempt.getStartedAt() == null ? null : Duration.between(attempt.getStartedAt(), now).toMillis();
        attempts.lambda()
            .set(HeronTaskAttempt::getStatus, status.name())
            .set(HeronTaskAttempt::getOutputHash, outputHash)
            .set(HeronTaskAttempt::getErrorCode, errorCode)
            .set(HeronTaskAttempt::getErrorReason, errorReason)
            .set(HeronTaskAttempt::getFinishedAt, now)
            .set(HeronTaskAttempt::getElapsedMs, elapsed)
            .set(HeronTaskAttempt::getUpdateTime, now)
            .eq(HeronTaskAttempt::getId, attempt.getId())
            .eq(HeronTaskAttempt::getStatus, AttemptStatus.running.name())
            .update();
    }
}
