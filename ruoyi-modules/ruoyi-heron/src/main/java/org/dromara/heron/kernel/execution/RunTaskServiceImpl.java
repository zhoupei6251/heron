package org.dromara.heron.kernel.execution;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.domain.vo.RunEventVo;
import org.dromara.heron.domain.vo.RunGraphVo;
import org.dromara.heron.domain.vo.RunTaskDetailVo;
import org.dromara.heron.domain.vo.RunTaskVo;
import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.api.contract.RunPlan;
import org.dromara.heron.kernel.observability.RunMetrics;
import org.dromara.heron.kernel.run.RunPlanRegistry;
import org.dromara.heron.kernel.run.RunProjectAccessRouter;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronRunEventMapper;
import org.dromara.heron.persistence.mapper.HeronRunTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTaskAttemptMapper;
import org.dromara.heron.persistence.mapper.HeronTaskDependencyMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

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

    private RunTaskEvents eventLog;
    private RunTaskDependencies graph;
    private RunTaskPlanning planning;
    private RunTaskLeases leases;
    private RunTaskSupport support;
    private RunTaskQueries queries;

    private synchronized void init() {
        if (eventLog != null) {
            return;
        }
        eventLog = new RunTaskEvents(events);
        graph = new RunTaskDependencies(runTasks, dependencies);
        planning = new RunTaskPlanning(runTasks, dependencies, productions, plans, eventLog);
        leases = new RunTaskLeases(runTasks, attempts, productions, plans, eventLog, graph);
        leases.metrics(metrics);
        support = new RunTaskSupport(productions, projectAccess);
        queries = new RunTaskQueries(runTasks, attempts, dependencies, events, productions, plans, support, graph, eventLog);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void planPipelineTask(HeronProductionTask run) {
        init();
        planning.planPipelineTask(run);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void planPipelineTask(HeronProductionTask run, RunPlan plan) {
        init();
        planning.planPipelineTask(run, plan);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void planPipelineTasks(long runId) {
        init();
        HeronProductionTask run = productions.selectById(runId);
        if (run != null) {
            planning.planPipelineTask(run);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public HeronRunTask ensurePipelineTask(long runId) {
        init();
        HeronProductionTask run = productions.selectById(runId);
        if (run == null) {
            return null;
        }
        HeronRunTask legacy = runTasks.byRunNode(runId, RunTaskPlanning.PIPELINE_NODE);
        if (legacy != null) {
            return legacy;
        }
        planning.planPipelineTask(run);
        return leases.nextReady(runId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public HeronRunTask nextReady(long runId) {
        init();
        return leases.nextReady(runId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void recoverStale(long runId, String runToken) {
        init();
        leases.recoverStale(runId, runToken);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public HeronRunTask startAttempt(long runTaskId, ProductionRunVo run, String workerId) {
        init();
        return leases.startAttempt(runTaskId, run, workerId);
    }

    @Override
    public boolean heartbeat(HeronRunTask task) {
        init();
        return leases.heartbeat(task);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean succeed(HeronRunTask task, ProductionResultVo result, long versionId) {
        init();
        return leases.succeed(task, result, versionId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean fail(HeronRunTask task, String code, String reason) {
        init();
        return leases.fail(task, code, reason);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean cancelled(HeronRunTask task) {
        init();
        return leases.cancelled(task);
    }

    @Override
    public List<RunTaskVo> queryTasks(long runId) {
        init();
        return queries.queryTasks(runId);
    }

    @Override
    public RunTaskDetailVo queryDetail(long taskId) {
        init();
        return queries.queryDetail(taskId);
    }

    @Override
    public RunGraphVo graph(long runId) {
        init();
        return queries.graph(runId);
    }

    @Override
    public List<RunEventVo> events(long runId, Long afterSeq) {
        init();
        return queries.events(runId, afterSeq);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public RunTaskVo retry(long taskId) {
        init();
        return queries.retry(taskId);
    }

    @Override
    public String inputsJson(long taskId) {
        init();
        return queries.inputsJson(taskId);
    }

    @Override
    public boolean hasUpstream(long taskId) {
        init();
        return graph.hasUpstream(taskId);
    }

    @Override
    public boolean isTerminal(long taskId) {
        init();
        return graph.isTerminal(taskId);
    }

    @Override
    public void recordEvent(long runId, Long taskId, String eventType, String payload) {
        init();
        eventLog.record(runId, taskId, eventType, payload);
    }
}
