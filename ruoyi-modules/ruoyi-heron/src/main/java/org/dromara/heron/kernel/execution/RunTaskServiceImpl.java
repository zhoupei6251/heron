package org.dromara.heron.kernel.execution;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronRunEvent;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.HeronTaskAttempt;
import org.dromara.heron.domain.HeronTaskDependency;
import org.dromara.heron.domain.enums.AttemptStatus;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.enums.ProductionStatus;
import org.dromara.heron.domain.enums.RunTaskStatus;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.domain.vo.RunEdgeVo;
import org.dromara.heron.domain.vo.RunEventVo;
import org.dromara.heron.domain.vo.RunGraphVo;
import org.dromara.heron.domain.vo.RunTaskAttemptVo;
import org.dromara.heron.domain.vo.RunTaskDetailVo;
import org.dromara.heron.domain.vo.RunTaskVo;
import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.kernel.observability.RunMetrics;
import org.dromara.heron.api.contract.RunNodeSpec;
import org.dromara.heron.api.contract.RunPlan;
import org.dromara.heron.kernel.run.RunPlanRegistry;
import org.dromara.heron.kernel.run.RunPlanValidator;
import org.dromara.heron.kernel.run.RunProjectAccessRouter;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronRunEventMapper;
import org.dromara.heron.persistence.mapper.HeronRunTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTaskAttemptMapper;
import org.dromara.heron.persistence.mapper.HeronTaskDependencyMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 子任务生命周期实现。
 *
 * <p>调度内核只认 {@link RunPlanRegistry} 给出的节点集合：视频与图文共用租约、CAS、
 * 依赖、Attempt 和事件语义，但各自保留自己的 Project 表和阶段执行器。
 *
 * <p>关键不变量：
 * <ul>
 *   <li>领取必须命中 {@code queued/ready + 无租约} 的 CAS，两个 Worker 不会同时开始同一节点；</li>
 *   <li>成功、失败、取消写回必须同时匹配 taskId 与 leaseToken，迟到 Worker 不能覆盖新状态；</li>
 *   <li>只有直接上游的已成功输出才能作为本节点输入，缺输出直接失败而不是猜一个状态；</li>
 *   <li>重试节点时清空全部下游旧输出，避免用过期结果继续组装。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RunTaskServiceImpl implements IRunTaskService {

    private static final String PIPELINE_NODE = "run.pipeline";
    private static final int DEFAULT_PRIORITY = 100;
    private static final int LEASE_SECONDS = 60;
    private static final int PRIORITY_STEP = 10;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HeronRunTaskMapper runTasks;
    private final HeronTaskAttemptMapper attempts;
    private final HeronTaskDependencyMapper dependencies;
    private final HeronRunEventMapper events;
    private final HeronProductionTaskMapper productions;
    private final RunPlanRegistry plans;
    private final RunProjectAccessRouter projectAccess;

    /** 指标是旁路观测，不应阻断执行；单测不注入时保持空实现。 */
    @Autowired(required = false)
    private RunMetrics metrics;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void planPipelineTask(HeronProductionTask run) {
        if (run == null || run.getId() == null || run.getProjectId() == null) {
            return;
        }
        RunPlan plan = plans.plan(run);
        if (plan == null) {
            return;
        }
        planPipelineTask(run, plan);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void planPipelineTask(HeronProductionTask run, RunPlan plan) {
        if (run == null || run.getId() == null || run.getProjectId() == null || plan == null) {
            return;
        }
        // 旧 Run 的单个 run.pipeline 节点由旧执行器整条执行，不能再补阶段节点。
        if (runTasks.byRunNode(run.getId(), PIPELINE_NODE) != null) {
            return;
        }
        List<HeronRunTask> existingTasks = runTasks.selectByRun(run.getId());
        // 首版 Vibe Run 没有 graph_version；已有节点却没有图版本，说明它是旧图，必须原样恢复。
        if (!existingTasks.isEmpty() && run.getGraphVersion() == null) {
            log.debug("Run 已有旧图节点且无图版本，保持原图 runId={}", run.getId());
            return;
        }
        if (!existingTasks.isEmpty() && !Objects.equals(run.getGraphVersion(), plan.graphVersion())) {
            log.info("Run 已冻结其他图版本，跳过重规划 runId={} planned={} existing={}",
                run.getId(), plan.graphVersion(), run.getGraphVersion());
            return;
        }
        // 计划自校验先于任何写入：未知上游 / 重复节点键 / 成环直接拒绝，不落节点也不落边。
        RunPlanValidator.validate(plan);

        persistGraphVersion(run, plan.graphVersion());

        Map<String, HeronRunTask> existing = new HashMap<>();
        for (HeronRunTask task : existingTasks) {
            existing.put(task.getNodeKey(), task);
        }
        Map<String, Long> ids = new LinkedHashMap<>();
        int priority = PRIORITY_STEP;
        for (RunNodeSpec node : plan.nodes()) {
            HeronRunTask task = existing.get(node.nodeKey());
            if (task == null) {
                task = new HeronRunTask();
                task.setId(IdUtil.getSnowflakeNextId());
                task.setRunId(run.getId());
                task.setProjectId(run.getProjectId());
                task.setNodeKey(node.nodeKey());
                task.setTaskType(node.taskType());
                task.setExecutorType(node.executorType());
                task.setExecutorKey(node.executorKey());
                task.setStatus(RunTaskStatus.queued.name());
                task.setInputSnapshot(run.getInputSnapshot());
                task.setInputHash(run.getInputHash());
                task.setAttemptCount(0);
                task.setMaxAttempts(node.maxAttempts());
                task.setPriority(priority);
                if (runTasks.insert(task) != 1) {
                    throw new HeronBusinessException(503, "run_task_insert_failed", "子任务写入失败");
                }
                recordEvent(run.getId(), task.getId(), "task_planned", "{\"nodeKey\":\"" + node.nodeKey() + "\"}");
            }
            ids.put(node.nodeKey(), task.getId());
            priority += PRIORITY_STEP;
        }
        reconcileDependencies(run.getId(), plan, ids, existing.keySet());
        log.info("Run 执行计划已就绪 runId={} graph={} nodes={}", run.getId(), plan.graphVersion(), plan.nodes().size());
    }

    private void persistGraphVersion(HeronProductionTask run, String graphVersion) {
        if (Objects.equals(run.getGraphVersion(), graphVersion)) {
            return;
        }
        productions.lambda()
            .set(HeronProductionTask::getGraphVersion, graphVersion)
            .set(HeronProductionTask::getUpdateTime, LocalDateTime.now())
            .eq(HeronProductionTask::getId, run.getId())
            .update();
        run.setGraphVersion(graphVersion);
    }

    /**
     * 依赖边写入与校验分离：
     * <ul>
     *   <li>本次新建节点对应的边在规划事务内写入；</li>
     *   <li>已存在节点集合按冻结计划逐条校验：计划声明的边必须已在依赖表中，缺失即抛明确错误，
     *       不再像旧实现那样静默跳过、把下游误判成“无上游”可直接 ready；</li>
     *   <li>重复调用幂等：已存在的边不重复插入，也不二次报错。</li>
     * </ul>
     *
     * @param existingNodeKeys 本次规划前已存在的节点键集合
     */
    private void reconcileDependencies(long runId, RunPlan plan, Map<String, Long> ids,
                                       Set<String> existingNodeKeys) {
        Set<String> persisted = new HashSet<>();
        for (HeronTaskDependency edge : dependencies.selectByRun(runId)) {
            persisted.add(edge.getTaskId() + ":" + edge.getDependsOnTaskId());
        }
        for (RunNodeSpec node : plan.nodes()) {
            Long taskId = ids.get(node.nodeKey());
            for (String upstreamKey : node.dependsOn()) {
                Long dependsOn = ids.get(upstreamKey);
                String edgeKey = taskId + ":" + dependsOn;
                if (persisted.contains(edgeKey)) {
                    continue;
                }
                boolean downstreamIsNew = !existingNodeKeys.contains(node.nodeKey());
                if (!downstreamIsNew) {
                    throw new HeronBusinessException(409, "run_task_dependency_missing",
                        "冻结计划声明的依赖边缺失 runId=" + runId + " node=" + node.nodeKey()
                            + " upstream=" + upstreamKey);
                }
                HeronTaskDependency edge = new HeronTaskDependency();
                edge.setId(IdUtil.getSnowflakeNextId());
                edge.setRunId(runId);
                edge.setTaskId(taskId);
                edge.setDependsOnTaskId(dependsOn);
                edge.setDependencyType("success");
                dependencies.insert(edge);
                persisted.add(edgeKey);
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void planPipelineTasks(long runId) {
        HeronProductionTask run = productions.selectById(runId);
        if (run != null) {
            planPipelineTask(run);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public HeronRunTask ensurePipelineTask(long runId) {
        HeronProductionTask run = productions.selectById(runId);
        if (run == null) {
            return null;
        }
        HeronRunTask legacy = runTasks.byRunNode(runId, PIPELINE_NODE);
        if (legacy != null) {
            return legacy;
        }
        planPipelineTask(run);
        return nextReady(runId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public HeronRunTask nextReady(long runId) {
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
        Map<Long, List<Long>> dependsOn = dependencyMap(runId);
        for (HeronRunTask task : tasks) {
            String status = task.getStatus();
            if (!RunTaskStatus.queued.name().equals(status) && !RunTaskStatus.ready.name().equals(status)) {
                continue;
            }
            List<Long> upstream = plan == null
                ? dependsOn.getOrDefault(task.getId(), List.of())
                : requiredUpstream(runId, plan, task, byNodeKey, dependsOn);
            if (succeeded.containsAll(upstream)) {
                return task;
            }
        }
        return null;
    }

    /**
     * 冻结图就绪判定：以计划声明的上游为准。
     *
     * <p>fail-closed 依据：计划里声明了上游、但依赖表缺边（或上游任务行缺失）时，不能把该节点
     * 当成“无上游”直接解锁；这里抛明确数据错误，由恢复流程暴露图不一致，而不是静默误调度。
     */
    private List<Long> requiredUpstream(long runId, RunPlan plan, HeronRunTask task,
                                        Map<String, HeronRunTask> byNodeKey,
                                        Map<Long, List<Long>> persistedEdges) {
        RunNodeSpec spec = plan.nodes().stream()
            .filter(node -> node.nodeKey().equals(task.getNodeKey()))
            .findFirst().orElse(null);
        if (spec == null) {
            // 任务行不在冻结计划内：退回已持久化边判定，不替坏图补依赖。
            return persistedEdges.getOrDefault(task.getId(), List.of());
        }
        Set<Long> persisted = new HashSet<>(persistedEdges.getOrDefault(task.getId(), List.of()));
        List<Long> required = new ArrayList<>();
        for (String upstreamKey : spec.dependsOn()) {
            HeronRunTask upstream = byNodeKey.get(upstreamKey);
            if (upstream == null || !persisted.contains(upstream.getId())) {
                throw new HeronBusinessException(409, "run_task_dependency_missing",
                    "冻结计划声明的依赖边缺失 runId=" + runId + " node=" + task.getNodeKey()
                        + " upstream=" + upstreamKey);
            }
            required.add(upstream.getId());
        }
        return required;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void recoverStale(long runId, String runToken) {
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
                recordEvent(runId, task.getId(), "task_requeued", "{\"reason\":\"lease_expired\"}");
                log.warn("回收失联阶段节点 runId={} taskId={} node={}", runId, task.getId(), task.getNodeKey());
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public HeronRunTask startAttempt(long runTaskId, ProductionRunVo run, String workerId) {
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
            input = resolveInputs(task);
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
        recordEvent(task.getRunId(), task.getId(), "task_started", "{\"attemptNo\":" + attemptNo + "}");
        return runTasks.selectById(runTaskId);
    }

    @Override
    public boolean heartbeat(HeronRunTask task) {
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

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean succeed(HeronRunTask task, ProductionResultVo result, long versionId) {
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
        recordEvent(task.getRunId(), task.getId(), "task_succeeded", "{\"versionId\":" + versionId + "}");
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
        Map<Long, List<Long>> dependsOn = dependencyMap(task.getRunId());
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

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean fail(HeronRunTask task, String code, String reason) {
        LocalDateTime now = LocalDateTime.now();
        int affected = runTasks.lambda()
            .set(HeronRunTask::getStatus, RunTaskStatus.failed.name())
            .set(HeronRunTask::getErrorCode, truncate(code, 64))
            .set(HeronRunTask::getErrorReason, truncate(reason, 2000))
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
            truncate(code, 64), truncate(reason, 2000), now);
        blockDownstream(task);
        recordEvent(task.getRunId(), task.getId(), "task_failed",
            "{\"errorCode\":\"" + truncate(code, 64) + "\"}");
        return true;
    }

    /** 失败节点的所有下游置 blocked；重试时再由 retry 放回 queued。 */
    private void blockDownstream(HeronRunTask task) {
        for (Long id : downstream(task.getRunId(), task.getId())) {
            runTasks.lambda()
                .set(HeronRunTask::getStatus, RunTaskStatus.blocked.name())
                .set(HeronRunTask::getUpdateTime, LocalDateTime.now())
                .eq(HeronRunTask::getId, id)
                .in(HeronRunTask::getStatus, RunTaskStatus.queued.name(), RunTaskStatus.ready.name())
                .update();
        }
    }

    /** 从指定节点出发，沿依赖边收集全部下游任务 id。 */
    private Set<Long> downstream(long runId, long taskId) {
        Map<Long, List<Long>> children = new HashMap<>();
        for (HeronTaskDependency edge : dependencies.selectByRun(runId)) {
            children.computeIfAbsent(edge.getDependsOnTaskId(), key -> new ArrayList<>()).add(edge.getTaskId());
        }
        Set<Long> result = new HashSet<>();
        var queue = new java.util.ArrayDeque<Long>();
        queue.add(taskId);
        while (!queue.isEmpty()) {
            for (Long child : children.getOrDefault(queue.poll(), List.of())) {
                if (result.add(child)) {
                    queue.add(child);
                }
            }
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean cancelled(HeronRunTask task) {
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
        recordEvent(task.getRunId(), task.getId(), "task_cancelled", null);
        return true;
    }

    @Override
    public List<RunTaskVo> queryTasks(long runId) {
        requireRunScope(runId, queryPermission(runType(runId)));
        return taskViews(runId);
    }

    @Override
    public RunTaskDetailVo queryDetail(long taskId) {
        HeronRunTask task = runTasks.selectById(taskId);
        if (task == null) {
            throw new HeronAccessException();
        }
        HeronProductionTask run = requireRun(task.getRunId());
        projectAccess.require(task.getProjectId(), runType(run), queryPermission(runType(run)));
        List<RunTaskAttemptVo> history = attempts.selectByTask(taskId).stream()
            .map(item -> MapstructUtils.convert(item, RunTaskAttemptVo.class)).toList();
        return new RunTaskDetailVo(toVo(task), history);
    }

    @Override
    public RunGraphVo graph(long runId) {
        requireRunScope(runId, queryPermission(runType(runId)));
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

    @Override
    public List<RunEventVo> events(long runId, Long afterSeq) {
        requireRunScope(runId, queryPermission(runType(runId)));
        return events.selectAfter(runId, afterSeq).stream()
            .map(item -> MapstructUtils.convert(item, RunEventVo.class)).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public RunTaskVo retry(long taskId) {
        HeronRunTask task = runTasks.lockById(taskId);
        if (task == null) {
            throw new HeronAccessException();
        }
        HeronProductionTask run = requireRun(task.getRunId());
        projectAccess.require(task.getProjectId(), runType(run), generatePermission(runType(run)));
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
        Set<Long> downstream = downstream(task.getRunId(), taskId);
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
        recordEvent(task.getRunId(), taskId, "task_retry_requested", null);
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

    @Override
    public String inputsJson(long taskId) {
        HeronRunTask task = runTasks.selectById(taskId);
        if (task == null) {
            throw new HeronAccessException();
        }
        return resolveInputs(task);
    }

    @Override
    public boolean hasUpstream(long taskId) {
        HeronRunTask task = runTasks.selectById(taskId);
        if (task == null) {
            throw new HeronAccessException();
        }
        return dependencies.selectByRun(task.getRunId()).stream()
            .anyMatch(edge -> Objects.equals(edge.getTaskId(), taskId));
    }

    @Override
    public boolean isTerminal(long taskId) {
        HeronRunTask task = runTasks.selectById(taskId);
        if (task == null) {
            throw new HeronAccessException();
        }
        return dependencies.selectByRun(task.getRunId()).stream()
            .noneMatch(edge -> Objects.equals(edge.getDependsOnTaskId(), taskId));
    }

    /**
     * 解析本节点的不可变输入：只读取直接上游的已成功输出。
     *
     * <p>没有依赖的节点使用 Run 的冻结输入；任一直接上游缺失或未成功时失败，
     * 不允许用“最近一个成功节点”或工作目录里的残留状态代替。
     */
    private String resolveInputs(HeronRunTask task) {
        List<Long> upstreamIds = new ArrayList<>();
        for (HeronTaskDependency edge : dependencies.selectByRun(task.getRunId())) {
            if (Objects.equals(edge.getTaskId(), task.getId())) {
                upstreamIds.add(edge.getDependsOnTaskId());
            }
        }
        if (upstreamIds.isEmpty()) {
            return task.getInputSnapshot();
        }
        ObjectNode inputs = JSON.createObjectNode();
        for (Long upstreamId : upstreamIds) {
            HeronRunTask upstream = runTasks.selectById(upstreamId);
            if (upstream == null || !RunTaskStatus.succeeded.name().equals(upstream.getStatus())
                || upstream.getOutputSnapshot() == null) {
                throw new HeronBusinessException(409, "run_input_missing",
                    "直接上游节点没有可用输出：" + (upstream == null ? upstreamId : upstream.getNodeKey()));
            }
            inputs.put(upstream.getNodeKey(), upstream.getOutputSnapshot());
        }
        return inputs.toString();
    }

    @Override
    public void recordEvent(long runId, Long taskId, String eventType, String payload) {
        HeronRunEvent event = new HeronRunEvent();
        event.setId(IdUtil.getSnowflakeNextId());
        event.setRunId(runId);
        event.setTaskId(taskId);
        event.setEventType(eventType);
        event.setPayload(payload);
        event.setSeq(event.getId());
        event.setOccurredAt(LocalDateTime.now());
        events.insert(event);
    }

    private void finishAttempt(HeronRunTask task, String leaseToken, AttemptStatus status, String outputHash,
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

    private RunTaskVo toVo(HeronRunTask task) {
        RunTaskVo vo = MapstructUtils.convert(task, RunTaskVo.class);
        vo.setRetryable(retryable(task));
        return vo;
    }

    private Boolean retryable(HeronRunTask task) {
        if (task == null) {
            return false;
        }
        boolean state = RunTaskStatus.failed.name().equals(task.getStatus())
            || RunTaskStatus.cancelled.name().equals(task.getStatus())
            || RunTaskStatus.retry_wait.name().equals(task.getStatus());
        boolean attemptsLeft = task.getAttemptCount() != null
            && task.getMaxAttempts() != null
            && task.getAttemptCount() < task.getMaxAttempts();
        boolean known = !"external_outcome_unknown".equals(task.getErrorCode());
        return state && attemptsLeft && known;
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    private HeronProductionTask requireRunScope(long runId, String permission) {
        HeronProductionTask run = requireRun(runId);
        projectAccess.require(run.getProjectId(), runType(run), permission);
        return run;
    }

    private HeronProductionTask requireRun(long runId) {
        HeronProductionTask run = productions.selectById(runId);
        if (run == null) {
            throw new HeronAccessException();
        }
        return run;
    }

    private ProductionBizType runType(long runId) {
        return runType(requireRun(runId));
    }

    private static ProductionBizType runType(HeronProductionTask run) {
        try {
            return ProductionBizType.valueOf(run.getBizType());
        } catch (RuntimeException e) {
            throw new HeronBusinessException(409, "run_biz_type_unknown", "未知业务线：" + run.getBizType());
        }
    }

    private static String queryPermission(ProductionBizType type) {
        return type == ProductionBizType.article_v3 ? "heron:articleProject:query" : "heron:project:query";
    }

    private static String generatePermission(ProductionBizType type) {
        return type == ProductionBizType.article_v3 ? "heron:articleProject:generate" : "heron:project:generate";
    }

    private Map<Long, List<Long>> dependencyMap(long runId) {
        Map<Long, List<Long>> dependsOn = new HashMap<>();
        for (HeronTaskDependency edge : dependencies.selectByRun(runId)) {
            dependsOn.computeIfAbsent(edge.getTaskId(), key -> new ArrayList<>()).add(edge.getDependsOnTaskId());
        }
        return dependsOn;
    }
}
