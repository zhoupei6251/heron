package org.dromara.heron.video.pipeline;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.HeronTaskDependency;
import org.dromara.heron.domain.enums.RunTaskStatus;
import org.dromara.heron.kernel.execution.RunTaskServiceImpl;
import org.dromara.heron.api.contract.RunPlan;
import org.dromara.heron.api.contract.RunNodeSpec;
import org.dromara.heron.kernel.run.RunPlanRegistry;
import org.dromara.heron.kernel.run.RunProjectAccessRouter;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronRunEventMapper;
import org.dromara.heron.persistence.mapper.HeronRunTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTaskAttemptMapper;
import org.dromara.heron.persistence.mapper.HeronTaskDependencyMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 规划显式化与依赖校验：
 *
 * <ul>
 *   <li>首次规划在同一规划流程内写节点与依赖边；</li>
 *   <li>已有节点行但缺冻结依赖时抛明确错误，不隐式补建；</li>
 *   <li>重复规划幂等；</li>
 *   <li>计划的未知上游 / 成环在落库前拒绝；</li>
 *   <li>冻结图缺边时 nextReady fail-closed，不把下游当成无上游解锁。</li>
 * </ul>
 *
 * <p>纯 JUnit 5 + Mockito：mock mapper 直接 new {@link RunTaskServiceImpl}，不起 Spring 上下文、
 * 不连数据库、不调用模型。
 */
class RunTaskServicePlanTest {

    private static final long RUN = 200L;
    private static final String PIPELINE_NODE = "run.pipeline";

    private static RunPlan vibePlan() {
        return new RunPlan("vibe-dag/2", List.of(
            new RunNodeSpec(VibeStageOrchestrator.BRIEF, "production_brief", "JAVA", "brief.production", List.of()),
            new RunNodeSpec(VibeStageOrchestrator.EVIDENCE, "evidence_check", "JAVA", "evidence.validate",
                List.of(VibeStageOrchestrator.BRIEF)),
            new RunNodeSpec(VibeStageOrchestrator.DIRECTOR, "creative_director", "AGENT", "creative.director",
                List.of(VibeStageOrchestrator.EVIDENCE))));
    }

    private static HeronProductionTask run(String graphVersion) {
        HeronProductionTask run = new HeronProductionTask();
        run.setId(RUN);
        run.setProjectId(7L);
        run.setBizType("vibe_video");
        run.setGraphVersion(graphVersion);
        return run;
    }

    private static HeronRunTask task(long id, String nodeKey, RunTaskStatus status) {
        HeronRunTask task = new HeronRunTask();
        task.setId(id);
        task.setRunId(RUN);
        task.setNodeKey(nodeKey);
        task.setStatus(status.name());
        task.setPriority((int) id * 10);
        return task;
    }

    private static HeronTaskDependency edge(long taskId, long dependsOnTaskId) {
        HeronTaskDependency edge = new HeronTaskDependency();
        edge.setRunId(RUN);
        edge.setTaskId(taskId);
        edge.setDependsOnTaskId(dependsOnTaskId);
        edge.setDependencyType("success");
        return edge;
    }

    private static RunTaskServiceImpl service(HeronRunTaskMapper runTasks, HeronTaskDependencyMapper dependencies,
                                              HeronProductionTaskMapper productions, RunPlanRegistry plans) {
        return new RunTaskServiceImpl(runTasks, mock(HeronTaskAttemptMapper.class), dependencies,
            mock(HeronRunEventMapper.class), productions, plans, mock(RunProjectAccessRouter.class));
    }

    @Test
    @DisplayName("首次规划：节点行与依赖边在规划流程内写入")
    void firstPlanPersistsNodesAndEdges() {
        HeronProductionTask run = run("vibe-dag/2");
        HeronRunTaskMapper runTasks = mock(HeronRunTaskMapper.class);
        HeronTaskDependencyMapper dependencies = mock(HeronTaskDependencyMapper.class);
        when(runTasks.byRunNode(RUN, PIPELINE_NODE)).thenReturn(null);
        when(runTasks.selectByRun(RUN)).thenReturn(List.of());
        when(runTasks.insert(any(HeronRunTask.class))).thenReturn(1);

        RunTaskServiceImpl service = service(runTasks, dependencies,
            mock(HeronProductionTaskMapper.class), mock(RunPlanRegistry.class));

        service.planPipelineTask(run, vibePlan());

        verify(runTasks, times(3)).insert(any(HeronRunTask.class));
        verify(dependencies, times(2)).insert(any(HeronTaskDependency.class));
    }

    @Test
    @DisplayName("已有节点行但依赖表为空：规划抛明确错误，且不新增任何依赖行")
    void existingNodesWithoutEdgesRejectedAndNoEdgeInsert() {
        HeronProductionTask run = run("vibe-dag/2");
        HeronRunTaskMapper runTasks = mock(HeronRunTaskMapper.class);
        HeronTaskDependencyMapper dependencies = mock(HeronTaskDependencyMapper.class);
        when(runTasks.byRunNode(RUN, PIPELINE_NODE)).thenReturn(null);
        when(runTasks.selectByRun(RUN)).thenReturn(List.of(
            task(1, VibeStageOrchestrator.BRIEF, RunTaskStatus.succeeded),
            task(2, VibeStageOrchestrator.EVIDENCE, RunTaskStatus.queued),
            task(3, VibeStageOrchestrator.DIRECTOR, RunTaskStatus.queued)));
        when(dependencies.selectByRun(RUN)).thenReturn(List.of());

        RunTaskServiceImpl service = service(runTasks, dependencies,
            mock(HeronProductionTaskMapper.class), mock(RunPlanRegistry.class));

        HeronBusinessException e = assertThrows(HeronBusinessException.class,
            () -> service.planPipelineTask(run, vibePlan()));
        assertEquals("run_task_dependency_missing", e.getCode());
        verify(dependencies, never()).insert(any(HeronTaskDependency.class));
        verify(runTasks, never()).insert(any(HeronRunTask.class));
    }

    @Test
    @DisplayName("同一 Run 同计划重复规划：节点与边不重复写入，第二次调用不报错")
    void replanIsIdempotent() {
        HeronProductionTask run = run("vibe-dag/2");
        HeronRunTaskMapper runTasks = mock(HeronRunTaskMapper.class);
        HeronTaskDependencyMapper dependencies = mock(HeronTaskDependencyMapper.class);
        when(runTasks.byRunNode(RUN, PIPELINE_NODE)).thenReturn(null);
        // 第一次调用时空表；第二次调用时节点与边均已存在。
        when(runTasks.selectByRun(RUN)).thenReturn(
            List.of(),
            List.of(
                task(1, VibeStageOrchestrator.BRIEF, RunTaskStatus.succeeded),
                task(2, VibeStageOrchestrator.EVIDENCE, RunTaskStatus.queued),
                task(3, VibeStageOrchestrator.DIRECTOR, RunTaskStatus.queued)));
        when(dependencies.selectByRun(RUN)).thenReturn(
            List.of(),
            List.of(edge(2, 1), edge(3, 2)));
        when(runTasks.insert(any(HeronRunTask.class))).thenReturn(1);

        RunTaskServiceImpl service = service(runTasks, dependencies,
            mock(HeronProductionTaskMapper.class), mock(RunPlanRegistry.class));

        service.planPipelineTask(run, vibePlan());
        assertDoesNotThrow(() -> service.planPipelineTask(run, vibePlan()));

        verify(runTasks, times(3)).insert(any(HeronRunTask.class));
        verify(dependencies, times(2)).insert(any(HeronTaskDependency.class));
    }

    @Test
    @DisplayName("计划依赖未知节点键：规划阶段拒绝，不落节点也不落边")
    void planWithUnknownUpstreamRejectedBeforePersistence() {
        RunPlan badPlan = new RunPlan("vibe-dag/2", List.of(
            new RunNodeSpec(VibeStageOrchestrator.BRIEF, "production_brief", "JAVA", "brief.production", List.of()),
            new RunNodeSpec(VibeStageOrchestrator.DIRECTOR, "creative_director", "AGENT", "creative.director",
                List.of("ghost.node"))));
        HeronProductionTask run = run("vibe-dag/2");
        HeronRunTaskMapper runTasks = mock(HeronRunTaskMapper.class);
        HeronTaskDependencyMapper dependencies = mock(HeronTaskDependencyMapper.class);
        when(runTasks.byRunNode(RUN, PIPELINE_NODE)).thenReturn(null);
        when(runTasks.selectByRun(RUN)).thenReturn(List.of());

        RunTaskServiceImpl service = service(runTasks, dependencies,
            mock(HeronProductionTaskMapper.class), mock(RunPlanRegistry.class));

        HeronBusinessException e = assertThrows(HeronBusinessException.class,
            () -> service.planPipelineTask(run, badPlan));
        assertEquals("run_plan_invalid_dependency", e.getCode());
        verify(runTasks, never()).insert(any(HeronRunTask.class));
        verify(dependencies, never()).insert(any(HeronTaskDependency.class));
    }

    @Test
    @DisplayName("计划成环：规划阶段拒绝，不落节点也不落边")
    void planWithCycleRejectedBeforePersistence() {
        RunPlan cyclePlan = new RunPlan("vibe-dag/2", List.of(
            new RunNodeSpec(VibeStageOrchestrator.BRIEF, "production_brief", "JAVA", "brief.production",
                List.of(VibeStageOrchestrator.DIRECTOR)),
            new RunNodeSpec(VibeStageOrchestrator.DIRECTOR, "creative_director", "AGENT", "creative.director",
                List.of(VibeStageOrchestrator.BRIEF))));
        HeronProductionTask run = run("vibe-dag/2");
        HeronRunTaskMapper runTasks = mock(HeronRunTaskMapper.class);
        HeronTaskDependencyMapper dependencies = mock(HeronTaskDependencyMapper.class);
        when(runTasks.byRunNode(RUN, PIPELINE_NODE)).thenReturn(null);
        when(runTasks.selectByRun(RUN)).thenReturn(List.of());

        RunTaskServiceImpl service = service(runTasks, dependencies,
            mock(HeronProductionTaskMapper.class), mock(RunPlanRegistry.class));

        HeronBusinessException e = assertThrows(HeronBusinessException.class,
            () -> service.planPipelineTask(run, cyclePlan));
        assertEquals("run_plan_cycle", e.getCode());
        verify(runTasks, never()).insert(any(HeronRunTask.class));
        verify(dependencies, never()).insert(any(HeronTaskDependency.class));
    }

    @Test
    @DisplayName("边齐全时 DIRECTOR 不可能先于 EVIDENCE 就绪；EVIDENCE 成功后才解锁 DIRECTOR")
    void directorNotReadyBeforeEvidenceWithCompleteEdges() {
        HeronProductionTask run = run("vibe-dag/2");
        HeronRunTaskMapper runTasks = mock(HeronRunTaskMapper.class);
        HeronTaskDependencyMapper dependencies = mock(HeronTaskDependencyMapper.class);
        HeronProductionTaskMapper productions = mock(HeronProductionTaskMapper.class);
        RunPlanRegistry plans = mock(RunPlanRegistry.class);
        when(productions.selectById(RUN)).thenReturn(run);
        when(plans.plan(run)).thenReturn(vibePlan());
        when(runTasks.selectByRun(RUN)).thenReturn(List.of(
            task(1, VibeStageOrchestrator.BRIEF, RunTaskStatus.succeeded),
            task(2, VibeStageOrchestrator.EVIDENCE, RunTaskStatus.queued),
            task(3, VibeStageOrchestrator.DIRECTOR, RunTaskStatus.queued)));
        when(dependencies.selectByRun(RUN)).thenReturn(List.of(edge(2, 1), edge(3, 2)));

        RunTaskServiceImpl service = service(runTasks, dependencies, productions, plans);

        HeronRunTask next = service.nextReady(RUN);
        assertNotNull(next);
        assertEquals(2L, next.getId());
        assertEquals(VibeStageOrchestrator.EVIDENCE, next.getNodeKey());

        when(runTasks.selectByRun(RUN)).thenReturn(List.of(
            task(1, VibeStageOrchestrator.BRIEF, RunTaskStatus.succeeded),
            task(2, VibeStageOrchestrator.EVIDENCE, RunTaskStatus.succeeded),
            task(3, VibeStageOrchestrator.DIRECTOR, RunTaskStatus.queued)));
        HeronRunTask ready = service.nextReady(RUN);
        assertNotNull(ready);
        assertEquals(3L, ready.getId());
        assertEquals(VibeStageOrchestrator.DIRECTOR, ready.getNodeKey());
    }

    @Test
    @DisplayName("冻结图缺依赖边：nextReady 抛明确数据错误，而不是把下游当无上游静默解锁")
    void nextReadyFailsClosedWhenDeclaredEdgeMissing() {
        HeronProductionTask run = run("vibe-dag/2");
        HeronRunTaskMapper runTasks = mock(HeronRunTaskMapper.class);
        HeronTaskDependencyMapper dependencies = mock(HeronTaskDependencyMapper.class);
        HeronProductionTaskMapper productions = mock(HeronProductionTaskMapper.class);
        RunPlanRegistry plans = mock(RunPlanRegistry.class);
        when(productions.selectById(RUN)).thenReturn(run);
        when(plans.plan(run)).thenReturn(vibePlan());
        when(runTasks.selectByRun(RUN)).thenReturn(List.of(
            task(1, VibeStageOrchestrator.BRIEF, RunTaskStatus.succeeded),
            task(2, VibeStageOrchestrator.EVIDENCE, RunTaskStatus.queued),
            task(3, VibeStageOrchestrator.DIRECTOR, RunTaskStatus.queued)));
        when(dependencies.selectByRun(RUN)).thenReturn(List.of());

        RunTaskServiceImpl service = service(runTasks, dependencies, productions, plans);

        HeronBusinessException e = assertThrows(HeronBusinessException.class,
            () -> service.nextReady(RUN));
        assertEquals("run_task_dependency_missing", e.getCode());
    }
}
