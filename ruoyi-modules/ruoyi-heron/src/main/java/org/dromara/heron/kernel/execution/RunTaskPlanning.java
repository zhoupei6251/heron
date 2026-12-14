package org.dromara.heron.kernel.execution;

import cn.hutool.core.util.IdUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.HeronTaskDependency;
import org.dromara.heron.domain.enums.RunTaskStatus;
import org.dromara.heron.api.contract.RunNodeSpec;
import org.dromara.heron.api.contract.RunPlan;
import org.dromara.heron.kernel.run.RunPlanRegistry;
import org.dromara.heron.kernel.run.RunPlanValidator;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronRunTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTaskDependencyMapper;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 冻结执行计划落库：节点行与依赖边，自 {@link RunTaskServiceImpl} 原样拆出。
 *
 * <p>事务由门面的 {@code @Transactional} 开启；本类不自己开事务。
 */
@Slf4j
final class RunTaskPlanning {
    static final String PIPELINE_NODE = "run.pipeline";
    private static final int PRIORITY_STEP = 10;

    private final HeronRunTaskMapper runTasks;
    private final HeronTaskDependencyMapper dependencies;
    private final HeronProductionTaskMapper productions;
    private final RunPlanRegistry plans;
    private final RunTaskEvents events;

    RunTaskPlanning(HeronRunTaskMapper runTasks, HeronTaskDependencyMapper dependencies,
                    HeronProductionTaskMapper productions, RunPlanRegistry plans, RunTaskEvents events) {
        this.runTasks = runTasks;
        this.dependencies = dependencies;
        this.productions = productions;
        this.plans = plans;
        this.events = events;
    }

    void planPipelineTask(HeronProductionTask run) {
        if (run == null || run.getId() == null || run.getProjectId() == null) {
            return;
        }
        RunPlan plan = plans.plan(run);
        if (plan == null) {
            return;
        }
        planPipelineTask(run, plan);
    }

    void planPipelineTask(HeronProductionTask run, RunPlan plan) {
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
                events.record(run.getId(), task.getId(), "task_planned", "{\"nodeKey\":\"" + node.nodeKey() + "\"}");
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
}
