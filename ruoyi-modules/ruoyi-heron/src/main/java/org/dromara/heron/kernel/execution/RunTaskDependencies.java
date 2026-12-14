package org.dromara.heron.kernel.execution;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.HeronTaskDependency;
import org.dromara.heron.domain.enums.RunTaskStatus;
import org.dromara.heron.api.contract.RunNodeSpec;
import org.dromara.heron.api.contract.RunPlan;
import org.dromara.heron.persistence.mapper.HeronRunTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTaskDependencyMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 依赖读取与输入解析：自 {@link RunTaskServiceImpl} 原样拆出。
 *
 * <p>只做读与校验（含 fail-closed 的冻结图就绪判定），写回仍在 {@link RunTaskLeases}。
 */
final class RunTaskDependencies {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HeronRunTaskMapper runTasks;
    private final HeronTaskDependencyMapper dependencies;

    RunTaskDependencies(HeronRunTaskMapper runTasks, HeronTaskDependencyMapper dependencies) {
        this.runTasks = runTasks;
        this.dependencies = dependencies;
    }

    Map<Long, List<Long>> dependencyMap(long runId) {
        Map<Long, List<Long>> dependsOn = new HashMap<>();
        for (HeronTaskDependency edge : dependencies.selectByRun(runId)) {
            dependsOn.computeIfAbsent(edge.getTaskId(), key -> new ArrayList<>()).add(edge.getDependsOnTaskId());
        }
        return dependsOn;
    }

    /** 从指定节点出发，沿依赖边收集全部下游任务 id。 */
    Set<Long> downstream(long runId, long taskId) {
        Map<Long, List<Long>> children = new HashMap<>();
        for (HeronTaskDependency edge : dependencies.selectByRun(runId)) {
            children.computeIfAbsent(edge.getDependsOnTaskId(), key -> new ArrayList<>()).add(edge.getTaskId());
        }
        Set<Long> result = new HashSet<>();
        var queue = new ArrayDeque<Long>();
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

    /**
     * 冻结图就绪判定：以计划声明的上游为准。
     *
     * <p>fail-closed 依据：计划里声明了上游、但依赖表缺边（或上游任务行缺失）时，不能把该节点
     * 当成“无上游”直接解锁；这里抛明确数据错误，由恢复流程暴露图不一致，而不是静默误调度。
     */
    List<Long> requiredUpstream(long runId, RunPlan plan, HeronRunTask task,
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

    /**
     * 解析本节点的不可变输入：只读取直接上游的已成功输出。
     *
     * <p>没有依赖的节点使用 Run 的冻结输入；任一直接上游缺失或未成功时失败，
     * 不允许用“最近一个成功节点”或工作目录里的残留状态代替。
     */
    String resolveInputs(HeronRunTask task) {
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

    boolean hasUpstream(long taskId) {
        HeronRunTask task = runTasks.selectById(taskId);
        if (task == null) {
            throw new HeronAccessException();
        }
        return dependencies.selectByRun(task.getRunId()).stream()
            .anyMatch(edge -> Objects.equals(edge.getTaskId(), taskId));
    }

    boolean isTerminal(long taskId) {
        HeronRunTask task = runTasks.selectById(taskId);
        if (task == null) {
            throw new HeronAccessException();
        }
        return dependencies.selectByRun(task.getRunId()).stream()
            .noneMatch(edge -> Objects.equals(edge.getDependsOnTaskId(), taskId));
    }
}
