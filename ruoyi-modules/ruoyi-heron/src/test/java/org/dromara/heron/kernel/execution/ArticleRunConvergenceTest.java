package org.dromara.heron.kernel.execution;

import java.util.ArrayList;
import java.util.List;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.HeronTaskDependency;
import org.dromara.heron.domain.enums.RunTaskStatus;
import org.dromara.heron.kernel.run.RunPlanRegistry;
import org.dromara.heron.kernel.run.RunProjectAccessRouter;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronRunEventMapper;
import org.dromara.heron.persistence.mapper.HeronRunTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTaskAttemptMapper;
import org.dromara.heron.persistence.mapper.HeronTaskDependencyMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 图文 V3 六节点：质量审核未通过时 bundle.freeze 不可能就绪。 */
@DisplayName("图文 V3：审核失败阻断成稿冻结")
class ArticleRunConvergenceTest {

    private static final long RUN = 2132764811564560384L;
    private static final List<String> NODES = List.of("research.fetch", "editorial.plan", "draft.compose",
        "visual.acquire", "quality.audit", "bundle.freeze");

    @Test
    @DisplayName("quality.audit 失败、bundle.freeze 已 blocked：没有就绪节点")
    void failedAuditLeavesFreezeBlocked() {
        assertNull(service(RunTaskStatus.failed, RunTaskStatus.blocked).nextReady(RUN));
    }

    @Test
    @DisplayName("blocked 写回前的窗口期：上游失败时 queued 的 bundle.freeze 也不会被领取")
    void failedAuditNeverReleasesAQueuedFreeze() {
        assertNull(service(RunTaskStatus.failed, RunTaskStatus.queued).nextReady(RUN));
    }

    @Test
    @DisplayName("审核仍在运行：成稿冻结不能提前执行")
    void runningAuditKeepsFreezeWaiting() {
        assertNull(service(RunTaskStatus.running, RunTaskStatus.queued).nextReady(RUN));
    }

    @Test
    @DisplayName("审核通过后才轮到 bundle.freeze")
    void passedAuditUnlocksFreeze() {
        assertEquals("bundle.freeze", service(RunTaskStatus.succeeded, RunTaskStatus.queued).nextReady(RUN).getNodeKey());
    }

    private RunTaskServiceImpl service(RunTaskStatus audit, RunTaskStatus freeze) {
        var tasks = new ArrayList<HeronRunTask>();
        for (int i = 0; i < NODES.size(); i++) {
            RunTaskStatus status = i < 4 ? RunTaskStatus.succeeded : i == 4 ? audit : freeze;
            var task = new HeronRunTask();
            task.setId(i + 1L);
            task.setRunId(RUN);
            task.setNodeKey(NODES.get(i));
            task.setStatus(status.name());
            task.setPriority((i + 1) * 10);
            tasks.add(task);
        }
        var edges = new ArrayList<HeronTaskDependency>();
        for (int i = 1; i < tasks.size(); i++) {
            var edge = new HeronTaskDependency();
            edge.setRunId(RUN);
            edge.setTaskId(tasks.get(i).getId());
            edge.setDependsOnTaskId(tasks.get(i - 1).getId());
            edge.setDependencyType("success");
            edges.add(edge);
        }
        var runTasks = mock(HeronRunTaskMapper.class);
        var dependencies = mock(HeronTaskDependencyMapper.class);
        when(runTasks.selectByRun(RUN)).thenReturn(tasks);
        when(dependencies.selectByRun(RUN)).thenReturn(edges);
        return new RunTaskServiceImpl(runTasks, mock(HeronTaskAttemptMapper.class), dependencies,
            mock(HeronRunEventMapper.class), mock(HeronProductionTaskMapper.class),
            mock(RunPlanRegistry.class), mock(RunProjectAccessRouter.class));
    }
}
