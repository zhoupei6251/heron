package org.dromara.heron.kernel.execution;

import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.enums.ProductionStatus;
import org.dromara.heron.domain.enums.RunTaskStatus;
import org.dromara.heron.domain.vo.RunEdgeVo;
import org.dromara.heron.domain.vo.RunEventVo;
import org.dromara.heron.domain.vo.RunGraphVo;
import org.dromara.heron.domain.vo.RunTaskAttemptVo;
import org.dromara.heron.domain.vo.RunTaskDetailVo;
import org.dromara.heron.domain.vo.RunTaskVo;
import org.dromara.heron.api.contract.RunNodeSpec;
import org.dromara.heron.api.contract.RunPlan;
import org.dromara.heron.kernel.run.RunPlanRegistry;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronRunEventMapper;
import org.dromara.heron.persistence.mapper.HeronRunTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTaskAttemptMapper;
import org.dromara.heron.persistence.mapper.HeronTaskDependencyMapper;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static org.dromara.heron.kernel.execution.RunTaskSupport.queryPermission;
import static org.dromara.heron.kernel.execution.RunTaskSupport.retryable;
import static org.dromara.heron.kernel.execution.RunTaskSupport.runType;
import static org.dromara.heron.kernel.execution.RunTaskSupport.toVo;

/** 执行任务的查询视图与重试：自 {@link RunTaskServiceImpl} 原样拆出，事务由门面开启。 */
@Slf4j
final class RunTaskQueries {
    private final HeronRunTaskMapper runTasks;
    private final HeronTaskAttemptMapper attempts;
    private final HeronTaskDependencyMapper dependencies;
    private final HeronRunEventMapper events;
    private final HeronProductionTaskMapper productions;
    private final RunPlanRegistry plans;
    private final RunTaskSupport support;
    private final RunTaskDependencies graph;
    private final RunTaskEvents eventLog;

    RunTaskQueries(HeronRunTaskMapper runTasks, HeronTaskAttemptMapper attempts,
                   HeronTaskDependencyMapper dependencies, HeronRunEventMapper events,
                   HeronProductionTaskMapper productions, RunPlanRegistry plans, RunTaskSupport support,
                   RunTaskDependencies graph, RunTaskEvents eventLog) {
        this.runTasks = runTasks;
        this.attempts = attempts;
        this.dependencies = dependencies;
        this.events = events;
        this.productions = productions;
        this.plans = plans;
        this.support = support;
        this.graph = graph;
        this.eventLog = eventLog;
    }

    List<RunTaskVo> queryTasks(long runId) {
        support.requireRunScope(runId, queryPermission(support.runType(runId)));
        return taskViews(runId);
    }

    RunTaskDetailVo queryDetail(long taskId) {
        HeronRunTask task = runTasks.selectById(taskId);
        if (task == null) {
            throw new HeronAccessException();
        }
        HeronProductionTask run = support.requireRun(task.getRunId());
        support.requireProject(task.getProjectId(), runType(run), queryPermission(runType(run)));
        List<RunTaskAttemptVo> history = attempts.selectByTask(taskId).stream()
            .map(item -> MapstructUtils.convert(item, RunTaskAttemptVo.class)).toList();
        return new RunTaskDetailVo(toVo(task), history);
    }

    RunGraphVo graph(long runId) {
        support.requireRunScope(runId, queryPermission(support.runType(runId)));
        List<RunTaskVo> nodes = taskViews(runId);
        List<RunEdgeVo> edges = dependencies.selectByRun(runId).stream()
            .map(item -> new RunEdgeVo(item.getTaskId(), item.getDependsOnTaskId(), item.getDependencyType()))
            .toList();
        return new RunGraphVo(nodes, edges);
    }

    /**
     * 任务视图统一从冻结执行计划补阶段名、说明、顺序和直接上游。
     *
     * <p>这些字段不落库，避免改文案时回写历史 Run；旧图或未知节点保持空值，由前端兜底。</p>
     */
    private List<RunTaskVo> taskViews(long runId) {
        HeronProductionTask run = productions.selectById(runId);
        RunPlan plan = run != null && run.getGraphVersion() != null ? plans.plan(run) : null;
        Map<String, RunNodeSpec> specs = new HashMap<>();
        Map<String, Integer> order = new HashMap<>();
        if (plan != null) {
            for (int i = 0; i < plan.nodes().size(); i++) {
                RunNodeSpec spec = plan.nodes().get(i);
                specs.put(spec.nodeKey(), spec);
                order.put(spec.nodeKey(), i + 1);
            }
        }
        List<HeronRunTask> tasks = new ArrayList<>(runTasks.selectByRun(runId));
        tasks.sort(Comparator.comparingInt(task -> order.getOrDefault(task.getNodeKey(), Integer.MAX_VALUE)));
        List<RunTaskVo> views = new ArrayList<>(tasks.size());
        for (HeronRunTask task : tasks) {
            RunTaskVo vo = toVo(task);
            RunNodeSpec spec = specs.get(task.getNodeKey());
            if (spec != null) {
                vo.setNodeLabel(spec.label());
                vo.setNodeDescription(spec.description());
                vo.setSequence(order.get(task.getNodeKey()));
                vo.setDependsOn(spec.dependsOn());
            }
            views.add(vo);
        }
        return views;
    }

    List<RunEventVo> events(long runId, Long afterSeq) {
        support.requireRunScope(runId, queryPermission(support.runType(runId)));
        return events.selectAfter(runId, afterSeq).stream()
            .map(item -> MapstructUtils.convert(item, RunEventVo.class)).toList();
    }

    RunTaskVo retry(long taskId) {
        HeronRunTask snapshot = runTasks.selectById(taskId);
        if (snapshot == null) {
            throw new HeronAccessException();
        }
        HeronProductionTask run = support.requireRun(snapshot.getRunId());
        if (!Objects.equals(snapshot.getProjectId(), run.getProjectId())) {
            throw new HeronAccessException();
        }
        // 先取得项目锁，再写 Run 和 Task；避免重试与新建、终结交叉持锁。
        support.requireForRetry(run);
        HeronRunTask task = runTasks.lockById(taskId);
        if (!Boolean.TRUE.equals(retryable(task))) {
            throw new HeronBusinessException(409, "run_task_not_retryable", "任务不满足重试条件");
        }
        LocalDateTime now = LocalDateTime.now();
        int affected = productions.lambda()
            .set(HeronProductionTask::getStatus, ProductionStatus.queued.name())
            .set(HeronProductionTask::getErrorCode, null)
            .set(HeronProductionTask::getErrorReason, null)
            .set(HeronProductionTask::getRunToken, null)
            .set(HeronProductionTask::getLeaseUntil, null)
            .set(HeronProductionTask::getHeartbeatAt, null)
            .set(HeronProductionTask::getCancelRequestedAt, null)
            .set(HeronProductionTask::getFinishedAt, null)
            .set(HeronProductionTask::getUpdateTime, now)
            .eq(HeronProductionTask::getId, run.getId())
            .in(HeronProductionTask::getStatus, ProductionStatus.failed.name(), ProductionStatus.cancelled.name())
            .updateCount();
        if (affected != 1) {
            throw new HeronBusinessException(409, "run_task_run_not_retryable", "Run 状态已变化，不能重试");
        }
        int taskAffected = resetTask(taskId, now);
        if (taskAffected != 1) {
            throw new HeronBusinessException(409, "run_task_state_changed", "子任务状态已变化，不能重试");
        }
        Set<Long> downstream = graph.downstream(task.getRunId(), taskId);
        if (!downstream.isEmpty()) {
            // 旧输出必须一起清空：只把状态改回 queued、保留 output_snapshot 会让下游继续用过期上游结果。
            runTasks.lambda()
                .set(HeronRunTask::getStatus, RunTaskStatus.queued.name())
                .set(HeronRunTask::getOutputSnapshot, null)
                .set(HeronRunTask::getOutputHash, null)
                .set(HeronRunTask::getErrorCode, null)
                .set(HeronRunTask::getErrorReason, null)
                .set(HeronRunTask::getLeaseToken, null)
                .set(HeronRunTask::getLeaseUntil, null)
                .set(HeronRunTask::getNextRetryAt, null)
                .set(HeronRunTask::getFinishedAt, null)
                .set(HeronRunTask::getUpdateTime, now)
                .in(HeronRunTask::getId, downstream)
                .in(HeronRunTask::getStatus, RunTaskStatus.blocked.name(), RunTaskStatus.queued.name(),
                    RunTaskStatus.ready.name(), RunTaskStatus.failed.name(), RunTaskStatus.cancelled.name(),
                    RunTaskStatus.retry_wait.name(), RunTaskStatus.succeeded.name())
                .update();
        }
        eventLog.record(task.getRunId(), taskId, "task_retry_requested", null);
        log.info("子任务重试 runId={} taskId={} attempt={}/{} downstream={}", task.getRunId(), taskId,
            task.getAttemptCount(), task.getMaxAttempts(), downstream.size());
        return toVo(runTasks.selectById(taskId));
    }

    private int resetTask(long taskId, LocalDateTime now) {
        return runTasks.lambda()
            .set(HeronRunTask::getStatus, RunTaskStatus.queued.name())
            .set(HeronRunTask::getOutputSnapshot, null)
            .set(HeronRunTask::getOutputHash, null)
            .set(HeronRunTask::getErrorCode, null)
            .set(HeronRunTask::getErrorReason, null)
            .set(HeronRunTask::getLeaseToken, null)
            .set(HeronRunTask::getLeaseUntil, null)
            .set(HeronRunTask::getNextRetryAt, null)
            .set(HeronRunTask::getFinishedAt, null)
            .set(HeronRunTask::getUpdateTime, now)
            .eq(HeronRunTask::getId, taskId)
            .in(HeronRunTask::getStatus, RunTaskStatus.failed.name(), RunTaskStatus.cancelled.name(),
                RunTaskStatus.retry_wait.name())
            .updateCount();
    }

    String inputsJson(long taskId) {
        HeronRunTask task = runTasks.selectById(taskId);
        if (task == null) {
            throw new HeronAccessException();
        }
        return graph.resolveInputs(task);
    }
}
