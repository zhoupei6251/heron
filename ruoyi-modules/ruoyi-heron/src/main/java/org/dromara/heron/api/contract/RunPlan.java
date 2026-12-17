package org.dromara.heron.api.contract;

import java.util.List;

/**
 * 一个 Run 的不可变执行计划。
 *
 * <p>计划一旦落成任务行就冻结：同一 Run 的恢复、重试都按 {@code graphVersion} 对应
 * 的节点集合执行，不允许部署新图后改写旧 Run 的依赖。
 *
 * @param graphVersion 图版本，如 {@code vibe-dag/2}、{@code article-legacy}
 * @param nodes        节点声明，顺序即默认调度优先级
 */
public record RunPlan(String graphVersion, List<RunNodeSpec> nodes) {

    public RunPlan {
        if (graphVersion == null || graphVersion.isBlank()) {
            throw new IllegalArgumentException("graphVersion 不能为空");
        }
        nodes = nodes == null ? List.of() : List.copyOf(nodes);
        if (nodes.isEmpty()) {
            throw new IllegalArgumentException("执行计划至少需要一个节点");
        }
    }
}
