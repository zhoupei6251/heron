package org.dromara.heron.studio.production;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronRunEvent;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.HeronTaskAttempt;
import org.dromara.heron.domain.HeronTaskDependency;
import org.dromara.heron.domain.HeronVideoProject;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.domain.vo.RunEdgeVo;
import org.dromara.heron.domain.vo.RunEventVo;
import org.dromara.heron.domain.vo.RunGraphVo;
import org.dromara.heron.domain.vo.RunTaskAttemptVo;
import org.dromara.heron.domain.vo.RunTaskDetailVo;
import org.dromara.heron.domain.vo.RunTaskVo;
import org.dromara.heron.domain.enums.AttemptStatus;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.enums.ProductionStatus;
import org.dromara.heron.domain.enums.RunTaskStatus;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronRunEventMapper;
import org.dromara.heron.persistence.mapper.HeronRunTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTaskAttemptMapper;
import org.dromara.heron.persistence.mapper.HeronTaskDependencyMapper;
import org.dromara.heron.persistence.mapper.HeronVideoProjectMapper;
import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 子任务生命周期实现。
 *
 * <p>新 Run 按 11 个阶段节点规划，节点之间线性依赖；旧 Run 若已有 {@code run.pipeline}
 * 单节点则保持原样，由旧执行器完成。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RunTaskServiceImpl implements IRunTaskService {

    private static final String PIPELINE_NODE = "run.pipeline";
    private static final String PIPELINE_EXECUTOR = "pipeline.full";
    private static final int DEFAULT_MAX_ATTEMPTS = 3;
    private static final int DEFAULT_PRIORITY = 100;
    private static final int LEASE_SECONDS = 60;

    /** 首批 11 个阶段节点；依赖是线性的，失败重试时只重跑当前节点及其下游。 */
    private static final List<NodeSpec> NODES = List.of(
        new NodeSpec(VibeStageOrchestrator.BRIEF, "production_brief", "JAVA", "brief.production", List.of()),
        new NodeSpec(VibeStageOrchestrator.EVIDENCE, "evidence_check", "JAVA", "evidence.validate",
            List.of(VibeStageOrchestrator.BRIEF)),
        new NodeSpec(VibeStageOrchestrator.DIRECTOR, "creative_director", "AGENT", "creative.director",
            List.of(VibeStageOrchestrator.BRIEF)),
        new NodeSpec(VibeStageOrchestrator.VISUAL, "visual_bible", "AGENT", "creative.visual_bible",
            List.of(VibeStageOrchestrator.DIRECTOR)),
        new NodeSpec(VibeStageOrchestrator.STORYBOARD, "storyboard", "AGENT", "creative.storyboard",
            List.of(VibeStageOrchestrator.VISUAL)),
        new NodeSpec(VibeStageOrchestrator.OPENING_RENDER, "opening_render", "PROCESS", "render.hyperframes",
            List.of(VibeStageOrchestrator.STORYBOARD)),
        new NodeSpec(VibeStageOrchestrator.OPENING_REVIEW, "opening_review", "AGENT", "review.opening",
            List.of(VibeStageOrchestrator.OPENING_RENDER)),
        new NodeSpec(VibeStageOrchestrator.SCENE_RENDER, "scene_render", "PROCESS", "render.hyperframes",
            List.of(VibeStageOrchestrator.OPENING_REVIEW)),
        new NodeSpec(VibeStageOrchestrator.FINAL_RENDER, "final_render", "PROCESS", "render.hyperframes",
            List.of(VibeStageOrchestrator.SCENE_RENDER)),
        new NodeSpec(VibeStageOrchestrator.FINAL_REVIEW, "final_review", "AGENT", "review.full",
            List.of(VibeStageOrchestrator.FINAL_RENDER)),
        new NodeSpec(VibeStageOrchestrator.FINALIZE, "finalize", "JAVA", "artifact.finalize",
            List.of(VibeStageOrchestrator.FINAL_REVIEW))
    );

    private record NodeSpec(String nodeKey, String taskType, String executorType, String executorKey,
                            List<String> dependsOn) { }

    private final HeronRunTaskMapper runTasks;
    private final HeronTaskAttemptMapper attempts;
    private final HeronTaskDependencyMapper dependencies;
    private final HeronRunEventMapper events;
    private final HeronProductionTaskMapper productions;
    private final HeronVideoProjectMapper projects;
    private final HeronAccessService access;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void planPipelineTask(HeronProductionTask run) {
        if (run == null || run.getId() == null || run.getProjectId() == null) {
            return;
        }
        // 只有准入到 vibe_video 的新 Run 才有阶段 DAG；旧 news_explainer 仍由旧 Runner 整条执行。
        if (!ProductionBizType.vibe_video.name().equals(run.getBizType())) {
            return;
        }
        // 旧 Run 已有单节点执行器，不能再补 11 节点，否则同一 Run 会被两套执行器争抢。
        if (runTasks.byRunNode(run.getId(), PIPELINE_NODE) != null) {
            return;
        }
        Map<String, HeronRunTask> existing = new HashMap<>();
        for (HeronRunTask task : runTasks.selectByRun(run.getId())) {
            existing.put(task.getNodeKey(), task);
        }
        Map<String, Long> ids = new LinkedHashMap<>();
        int priority = 10;
        for (NodeSpec node : NODES) {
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
                task.setMaxAttempts(DEFAULT_MAX_ATTEMPTS);
                task.setPriority(priority);
                if (runTasks.insert(task) != 1) {
                    throw new HeronBusinessException(503, "run_task_insert_failed", "子任务写入失败");
                }
                recordEvent(run.getId(), task.getId(), "task_planned", "{\"nodeKey\":\"" + node.nodeKey() + "\"}");
            }
            ids.put(node.nodeKey(), task.getId());
            priority += 10;
        }
        Set<String> linked = new HashSet<>();
        for (HeronTaskDependency edge : dependencies.selectByRun(run.getId())) {
            linked.add(edge.getTaskId() + ":" + edge.getDependsOnTaskId());
        }
        for (NodeSpec node : NODES) {
            for (String upstream : node.dependsOn()) {
                Long taskId = ids.get(node.nodeKey());
                Long dependsOn = ids.get(upstream);
                if (taskId == null || dependsOn == null || linked.contains(taskId + ":" + dependsOn)) {
                    continue;
                }
                HeronTaskDependency edge = new HeronTaskDependency();
                edge.setId(IdUtil.getSnowflakeNextId());
                edge.setRunId(run.getId());
                edge.setTaskId(taskId);
                edge.setDependsOnTaskId(dependsOn);
                edge.setDependencyType("success");
                dependencies.insert(edge);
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
        // 旧 Run 保持单节点路径。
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
        Set<Long> succeeded = new HashSet<>();
        for (HeronRunTask task : tasks) {
            if (RunTaskStatus.succeeded.name().equals(task.getStatus())) {
                succeeded.add(task.getId());
            }
        }
        Map<Long, List<Long>> dependsOn = new HashMap<>();
        for (HeronTaskDependency edge : dependencies.selectByRun(runId)) {
            dependsOn.computeIfAbsent(edge.getTaskId(), key -> new ArrayList<>()).add(edge.getDependsOnTaskId());
        }
        for (HeronRunTask task : tasks) {
            String status = task.getStatus();
            if (!RunTaskStatus.queued.name().equals(status) && !RunTaskStatus.ready.name().equals(status)) {
                continue;
            }
            List<Long> upstream = dependsOn.getOrDefault(task.getId(), List.of());
            if (succeeded.containsAll(upstream)) {
                return task;
            }
        }
        return null;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void recoverStale(long runId, String runToken) {
        LocalDateTime now = LocalDateTime.now();
        for (HeronRunTask task : runTasks.selectByRun(runId)) {
            if (!RunTaskStatus.running.name().equals(task.getStatus())
                || java.util.Objects.equals(task.getLeaseToken(), runToken)) {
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
                .updateCount();
            if (affected == 1) {
                finishAttempt(task, AttemptStatus.interrupted, null, null, "租约过期，重新排队", now);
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
        LocalDateTime now = LocalDateTime.now();
        // 每个阶段节点有自己的尝试次数；Run 的 attemptNo 只表示整条 Run 被重新领取的次数。
        int attemptNo = (task.getAttemptCount() == null ? 0 : task.getAttemptCount()) + 1;
        runTasks.lambda()
            .set(HeronRunTask::getStatus, RunTaskStatus.running.name())
            .set(HeronRunTask::getAttemptCount, attemptNo)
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
            .update();
        HeronTaskAttempt attempt = new HeronTaskAttempt();
        attempt.setId(IdUtil.getSnowflakeNextId());
        attempt.setRunId(task.getRunId());
        attempt.setTaskId(task.getId());
        attempt.setAttemptNo(attemptNo);
        attempt.setLeaseToken(run.runToken());
        attempt.setExecutorType(task.getExecutorType());
        attempt.setExecutorKey(task.getExecutorKey());
        attempt.setInputHash(task.getInputHash());
        attempt.setStatus(AttemptStatus.running.name());
        attempt.setStartedAt(now);
        attempts.insert(attempt);
        recordEvent(task.getRunId(), task.getId(), "task_started",
            "{\"attemptNo\":" + attemptNo + "}");
        return runTasks.selectById(runTaskId);
    }

    @Override
    public boolean heartbeat(HeronRunTask task) {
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
    public void succeed(HeronRunTask task, ProductionResultVo result, long versionId) {
        // 阶段状态优先落库：DAG 跨节点恢复以 output_snapshot 为准，resultJson 只是摘要。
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
            log.warn("子任务成功写回被拒：租约已失效 runId={} taskId={}", task.getRunId(), task.getId());
            return;
        }
        finishAttempt(task, AttemptStatus.succeeded, outputHash, null, null, now);
        unlockDependents(task);
        recordEvent(task.getRunId(), task.getId(), "task_succeeded",
            "{\"versionId\":" + versionId + "}");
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
        Map<Long, List<Long>> dependsOn = new HashMap<>();
        for (HeronTaskDependency edge : dependencies.selectByRun(task.getRunId())) {
            dependsOn.computeIfAbsent(edge.getTaskId(), key -> new ArrayList<>()).add(edge.getDependsOnTaskId());
        }
        for (HeronRunTask item : tasks) {
            if (!RunTaskStatus.queued.name().equals(item.getStatus())) {
                continue;
            }
            if (succeeded.containsAll(dependsOn.getOrDefault(item.getId(), List.of()))) {
                runTasks.lambda()
                    .set(HeronRunTask::getStatus, RunTaskStatus.ready.name())
                    .set(HeronRunTask::getUpdateTime, LocalDateTime.now())
                    .eq(HeronRunTask::getId, item.getId())
                    .update();
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void fail(HeronRunTask task, String code, String reason) {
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
            log.warn("子任务失败写回被拒：租约已失效 runId={} taskId={}", task.getRunId(), task.getId());
            return;
        }
        finishAttempt(task, AttemptStatus.failed, null,
            truncate(code, 64), truncate(reason, 2000), now);
        blockDownstream(task);
        recordEvent(task.getRunId(), task.getId(), "task_failed",
            "{\"errorCode\":\"" + truncate(code, 64) + "\"}");
    }

    /** 失败节点的所有下游置 blocked；重试时再由 resetDownstream 放回 queued。 */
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
    public void cancelled(HeronRunTask task) {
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
            log.warn("子任务取消写回被拒：租约已失效 runId={} taskId={}", task.getRunId(), task.getId());
            return;
        }
        finishAttempt(task, AttemptStatus.interrupted, null, null, "执行权失效", now);
        recordEvent(task.getRunId(), task.getId(), "task_cancelled", null);
    }

    @Override
    public List<RunTaskVo> queryTasks(long runId) {
        requireRunScope(runId, "heron:project:query");
        return runTasks.selectByRun(runId).stream().map(this::toVo).toList();
    }

    @Override
    public RunTaskDetailVo queryDetail(long taskId) {
        HeronRunTask task = runTasks.selectById(taskId);
        if (task == null) {
            throw new HeronAccessException();
        }
        requireProject(task.getProjectId(), "heron:project:query");
        List<RunTaskAttemptVo> history = attempts.selectByTask(taskId).stream()
            .map(item -> MapstructUtils.convert(item, RunTaskAttemptVo.class)).toList();
        return new RunTaskDetailVo(toVo(task), history);
    }

    @Override
    public RunGraphVo graph(long runId) {
        requireRunScope(runId, "heron:project:query");
        List<RunTaskVo> nodes = runTasks.selectByRun(runId).stream().map(this::toVo).toList();
        List<RunEdgeVo> edges = dependencies.selectByRun(runId).stream()
            .map(item -> new RunEdgeVo(item.getTaskId(), item.getDependsOnTaskId(), item.getDependencyType()))
            .toList();
        return new RunGraphVo(nodes, edges);
    }

    @Override
    public List<RunEventVo> events(long runId, Long afterSeq) {
        requireRunScope(runId, "heron:project:query");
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
        requireProject(task.getProjectId(), "heron:project:generate");
        if (!Boolean.TRUE.equals(retryable(task))) {
            throw new HeronBusinessException(409, "run_task_not_retryable", "任务不满足重试条件");
        }
        HeronProductionTask run = productions.selectById(task.getRunId());
        if (run == null) {
            throw new HeronBusinessException(404, "run_missing", "Run 不存在");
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
        int taskAffected = runTasks.lambda()
            .set(HeronRunTask::getStatus, RunTaskStatus.queued.name())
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
        if (taskAffected != 1) {
            throw new HeronBusinessException(409, "run_task_state_changed", "子任务状态已变化，不能重试");
        }
        Set<Long> downstream = downstream(task.getRunId(), taskId);
        if (!downstream.isEmpty()) {
            runTasks.lambda()
                .set(HeronRunTask::getStatus, RunTaskStatus.queued.name())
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
                    RunTaskStatus.retry_wait.name())
                .update();
        }
        recordEvent(task.getRunId(), taskId, "task_retry_requested", null);
        log.info("子任务重试 runId={} taskId={} attempt={}/{}", task.getRunId(), taskId,
            task.getAttemptCount(), task.getMaxAttempts());
        return toVo(runTasks.selectById(taskId));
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

    private void finishAttempt(HeronRunTask task, AttemptStatus status, String outputHash,
                               String errorCode, String errorReason, LocalDateTime now) {
        HeronTaskAttempt attempt = attempts.latest(task.getId());
        if (attempt == null) {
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

    private void requireRunScope(long runId, String permission) {        HeronProductionTask run = productions.selectById(runId);
        if (run == null) {
            throw new HeronAccessException();
        }
        requireProject(run.getProjectId(), permission);
    }

    private void requireProject(Long projectId, String permission) {
        if (projectId == null) {
            throw new HeronAccessException();
        }
        HeronVideoProject project = projects.selectById(projectId);
        if (project == null) {
            throw new HeronAccessException();
        }
        access.requireObject(project.getOwnerId(), ProductionBizType.vibe_video, permission);
    }
}
