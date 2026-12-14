package org.dromara.heron.kernel.run;

import org.dromara.heron.api.contract.RunPlan;
import org.dromara.heron.api.contract.RunNodeSpec;
import org.dromara.heron.domain.HeronBusinessException;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 执行计划自校验：规划落库前拒绝非法 {@link RunPlan}。
 *
 * <p>校验只依赖计划自身、不读数据库；未知上游、重复节点键与成环图在写入任何任务行或
 * 依赖边之前被拒绝，避免坏计划先落半截图再靠运行时补边。
 */
public final class RunPlanValidator {

    private RunPlanValidator() {
    }

    /**
     * @param plan 待校验计划
     * @throws HeronBusinessException 计划含未知上游、重复节点键或成环依赖
     */
    public static void validate(RunPlan plan) {
        if (plan == null) {
            throw new HeronBusinessException(409, "run_plan_invalid", "执行计划为空");
        }
        Map<String, RunNodeSpec> byKey = new HashMap<>();
        for (RunNodeSpec node : plan.nodes()) {
            RunNodeSpec previous = byKey.put(node.nodeKey(), node);
            if (previous != null) {
                throw new HeronBusinessException(409, "run_plan_invalid_dependency",
                    "执行计划存在重复节点键：" + node.nodeKey());
            }
        }
        for (RunNodeSpec node : plan.nodes()) {
            for (String upstream : node.dependsOn()) {
                if (!byKey.containsKey(upstream)) {
                    throw new HeronBusinessException(409, "run_plan_invalid_dependency",
                        "节点 " + node.nodeKey() + " 依赖不存在的节点 " + upstream);
                }
            }
        }
        if (hasCycle(plan.nodes())) {
            throw new HeronBusinessException(409, "run_plan_cycle",
                "执行计划存在成环依赖，无法调度");
        }
    }

    /** Kahn 拓扑排序：排不完所有节点即存在环。 */
    private static boolean hasCycle(List<RunNodeSpec> nodes) {
        Map<String, Set<String>> outgoing = new HashMap<>();
        Map<String, Integer> indegree = new HashMap<>();
        for (RunNodeSpec node : nodes) {
            outgoing.computeIfAbsent(node.nodeKey(), key -> new LinkedHashSet<>());
            indegree.putIfAbsent(node.nodeKey(), 0);
            for (String upstream : node.dependsOn()) {
                outgoing.computeIfAbsent(upstream, key -> new LinkedHashSet<>()).add(node.nodeKey());
                indegree.merge(node.nodeKey(), 1, Integer::sum);
            }
        }
        ArrayDeque<String> queue = new ArrayDeque<>();
        indegree.forEach((key, degree) -> {
            if (degree == 0) {
                queue.add(key);
            }
        });
        int visited = 0;
        while (!queue.isEmpty()) {
            String key = queue.poll();
            visited++;
            for (String child : outgoing.getOrDefault(key, Set.of())) {
                if (indegree.merge(child, -1, Integer::sum) == 0) {
                    queue.add(child);
                }
            }
        }
        return visited != nodes.size();
    }
}
