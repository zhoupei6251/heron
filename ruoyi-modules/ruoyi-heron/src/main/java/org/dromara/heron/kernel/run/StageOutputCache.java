package org.dromara.heron.kernel.run;

import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.domain.enums.RunTaskStatus;
import org.dromara.heron.domain.vo.RunTaskVo;
import org.springframework.stereotype.Component;

import java.util.Comparator;

/**
 * 阶段输出缓存：从已成功节点的 {@code output_snapshot} 取上游状态。
 *
 * <p>进程内存里的 priorState 在重启后会丢；工作目录也可能被清理。这里把
 * “当前节点之前最近一个成功节点”作为缓存键，读数据库快照，保证换机/重启后
 * 仍能从下一节点继续，而不是重新生成上游。
 */
@Component
public class StageOutputCache {

    private final IRunTaskService runTasks;

    public StageOutputCache(IRunTaskService runTasks) {
        this.runTasks = runTasks;
    }

    /**
     * @param runId     Run/Task ID
     * @param priority  当前节点优先级；为空表示没有上游可读
     * @return 上游最近成功节点的状态 JSON；没有时返回 null
     */
    public String priorState(long runId, Integer priority) {
        if (priority == null) {
            return null;
        }
        return runTasks.queryTasks(runId).stream()
            .filter(task -> task.getPriority() != null && task.getPriority() < priority)
            .filter(task -> RunTaskStatus.succeeded.name().equals(task.getStatus()))
            .max(Comparator.comparingInt(RunTaskVo::getPriority))
            .map(RunTaskVo::getOutputSnapshot)
            .orElse(null);
    }
}
