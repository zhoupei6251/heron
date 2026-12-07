package org.dromara.heron.content.topic;

import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.domain.HeronTopicDecision;
import org.dromara.heron.domain.HeronTopicReservation;
import org.dromara.heron.domain.HeronVideoProject;
import org.dromara.heron.domain.vo.NewsWorkVo;
import org.dromara.heron.domain.vo.ProductionReceiptVo;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTopicMapper;
import org.dromara.heron.persistence.mapper.HeronVideoProjectMapper;
import org.dromara.heron.studio.production.NewsWorkServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Topic Vibe 启动：幂等复用、产品线/路由硬门、冻结身份落库与冲突拒绝。纯 Mockito，不连数据库。
 */
class TopicVibeLaunchServiceTest {

    private TopicDecisionService decisions;
    private TopicReservationService reservations;
    private HeronTopicMapper topics;
    private HeronNewsCandidateMapper candidates;
    private HeronProductionTaskMapper tasks;
    private HeronVideoProjectMapper videoProjects;
    private HeronProductionTaskMapper productions;
    private NewsWorkServiceImpl newsWork;
    private IRunTaskService runTasks;
    private TopicFrozenSourceResolver frozenSources;

    @BeforeEach
    void setUp() {
        decisions = mock(TopicDecisionService.class);
        reservations = mock(TopicReservationService.class);
        topics = mock(HeronTopicMapper.class);
        candidates = mock(HeronNewsCandidateMapper.class);
        tasks = mock(HeronProductionTaskMapper.class);
        videoProjects = mock(HeronVideoProjectMapper.class);
        productions = mock(HeronProductionTaskMapper.class);
        newsWork = mock(NewsWorkServiceImpl.class);
        runTasks = mock(IRunTaskService.class);
        frozenSources = mock(TopicFrozenSourceResolver.class);
    }

    private TopicVibeLaunchService service() {
        return new TopicVibeLaunchService(decisions, reservations, topics, candidates, tasks,
            videoProjects, productions, newsWork, runTasks, frozenSources);
    }

    private static HeronTopicDecision decision(String line, String routeKey) {
        HeronTopicDecision decision = new HeronTopicDecision();
        decision.setId(1001L);
        decision.setTopicId(2001L);
        decision.setSnapshotId(3001L);
        decision.setSnapshotItemId(4001L);
        decision.setLine(line);
        decision.setDecision("ELIGIBLE");
        decision.setAccountId("tech");
        decision.setAngle("角度");
        decision.setAngleHash("angle-hash");
        decision.setRouteKey(routeKey);
        decision.setSourceType("NEWS");
        return decision;
    }

    private void stubHappyPath(HeronTopicDecision decision, HeronVideoProject existing) {
        when(decisions.requireEligible(eq(1001L), any())).thenReturn(decision);
        HeronTopic topic = new HeronTopic();
        topic.setId(2001L);
        topic.setTitle("冻结标题");
        when(topics.selectById(2001L)).thenReturn(topic);
        HeronTopicReservation reservation = new HeronTopicReservation();
        reservation.setId(5001L);
        reservation.setTopicId(2001L);
        reservation.setDecisionId(1001L);
        reservation.setStatus("ACTIVE");
        when(reservations.claimDecision(1001L, 1L)).thenReturn(reservation);
        when(frozenSources.firstHttps(2001L, 4001L))
            .thenReturn(new TopicSourceRef("NEWS", "src-1", "发布方", "https://example.com/a", 7001L));
        when(videoProjects.selectOne(any())).thenReturn(existing);
        when(candidates.insert(any(HeronNewsCandidate.class))).thenReturn(1);

        NewsWorkVo work = new NewsWorkVo();
        work.setId(8001L);
        when(newsWork.claimForAuto(any(), eq(1L))).thenReturn(work);
        when(newsWork.generateForAuto(eq(8001L), any(), any(), any(), any()))
            .thenReturn(new ProductionReceiptVo(9001L, null, 8001L, 0L, null));

        HeronProductionTask task = new HeronProductionTask();
        task.setId(9001L);
        when(tasks.selectById(9001L)).thenReturn(task);
        when(tasks.updateById(any(HeronProductionTask.class))).thenReturn(1);
        when(productions.selectByProject(anyLong())).thenReturn(List.of(task));
    }

    @Test
    @DisplayName("同一决策重复启动只建一个项目、只消费一次认领")
    void repeatLaunchReusesProjectAndConsumesOnce() {
        HeronTopicDecision decision = decision("VIDEO", "vibe_video:news");
        stubHappyPath(decision, null);
        HeronVideoProject existing = new HeronVideoProject();
        existing.setTopicDecisionId(1001L);
        existing.setTopicReservationId(5001L);
        when(videoProjects.selectOne(any())).thenReturn(null, existing);

        TopicVibeLaunchService.Launch first = service().launch(1001L, null, 1L);

        ArgumentCaptor<HeronVideoProject> captor = ArgumentCaptor.forClass(HeronVideoProject.class);
        verify(videoProjects).insert(captor.capture());
        existing.setId(captor.getValue().getId());

        TopicVibeLaunchService.Launch second = service().launch(1001L, null, 1L);

        assertEquals(first.projectId(), second.projectId());
        assertEquals(9001L, first.runId());
        assertEquals(9001L, second.runId());
        verify(videoProjects, org.mockito.Mockito.times(1)).insert(any(HeronVideoProject.class));
        verify(candidates, org.mockito.Mockito.times(1)).insert(any(HeronNewsCandidate.class));
        verify(newsWork, org.mockito.Mockito.times(1)).generateForAuto(anyLong(), any(), any(), any(), any());
        verify(reservations, org.mockito.Mockito.times(1)).claimDecision(1001L, 1L);
    }

    @Test
    @DisplayName("视频项目写入 Topic 身份：决策/认领/账号/角度哈希")
    void videoIdentityPersistedOnProject() {
        HeronTopicDecision decision = decision("VIDEO", "vibe_video:news");
        stubHappyPath(decision, null);

        service().launch(1001L, null, 1L);

        ArgumentCaptor<HeronVideoProject> captor = ArgumentCaptor.forClass(HeronVideoProject.class);
        verify(videoProjects).insert(captor.capture());
        HeronVideoProject project = captor.getValue();
        assertEquals(3001L, project.getTopicSnapshotId());
        assertEquals(1001L, project.getTopicDecisionId());
        assertEquals(5001L, project.getTopicReservationId());
        assertEquals("tech", project.getAccountId());
        assertEquals("angle-hash", project.getAngleHash());
        assertEquals("topic", project.getOriginType());
    }

    @Test
    @DisplayName("ARTICLE 决策不能走 Vibe 启动入口")
    void articleDecisionRejectedOnVibeEntry() {
        HeronTopicDecision decision = decision("ARTICLE", "article_v3:article");
        when(decisions.requireEligible(eq(1001L), any())).thenReturn(decision);

        org.dromara.heron.domain.HeronBusinessException ex = assertThrows(
            org.dromara.heron.domain.HeronBusinessException.class,
            () -> service().launch(1001L, null, 1L));
        assertEquals("topic_launch_line_mismatch", ex.getCode());
        verify(videoProjects, never()).insert(any(HeronVideoProject.class));
    }

    @Test
    @DisplayName("请求标题与冻结快照不一致必须拒绝")
    void requestTitleConflictRejected() {
        HeronTopicDecision decision = decision("VIDEO", "vibe_video:news");
        stubHappyPath(decision, null);

        TopicVibeLaunchService.Command command =
            new TopicVibeLaunchService.Command("别的标题", null, null, "tech");
        org.dromara.heron.domain.HeronBusinessException ex = assertThrows(
            org.dromara.heron.domain.HeronBusinessException.class,
            () -> service().launch(1001L, command, 1L));
        assertEquals("topic_launch_request_conflict", ex.getCode());
        verify(videoProjects, never()).insert(any(HeronVideoProject.class));
    }

    @Test
    @DisplayName("请求 URL 与冻结快照不一致必须拒绝")
    void requestUrlConflictRejected() {
        HeronTopicDecision decision = decision("VIDEO", "vibe_video:news");
        stubHappyPath(decision, null);

        TopicVibeLaunchService.Command command =
            new TopicVibeLaunchService.Command(null, null, "https://other.example.com/x", "tech");
        org.dromara.heron.domain.HeronBusinessException ex = assertThrows(
            org.dromara.heron.domain.HeronBusinessException.class,
            () -> service().launch(1001L, command, 1L));
        assertEquals("topic_launch_request_conflict", ex.getCode());
        verify(videoProjects, never()).insert(any(HeronVideoProject.class));
    }

}
