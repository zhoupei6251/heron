package org.dromara.heron.article.workbench;

import org.dromara.heron.intake.topic.TopicSourceRef;
import org.dromara.heron.intake.topic.TopicReservationService;
import org.dromara.heron.intake.topic.TopicFrozenSourceResolver;
import org.dromara.heron.intake.topic.TopicDecisionService;
import org.dromara.heron.config.properties.ArticleAutoProperties;
import org.dromara.heron.article.workbench.ArticleProjectService;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.domain.HeronTopicDecision;
import org.dromara.heron.domain.HeronTopicReservation;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTopicMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Topic 图文启动：幂等复用、产品线/路由硬门、冻结值优先与冲突拒绝。纯 Mockito，不连数据库。
 */
class TopicArticleLaunchServiceTest {

    private TopicDecisionService decisions;
    private TopicReservationService reservations;
    private HeronTopicMapper topics;
    private ArticleProjectService projects;
    private ArticleLaunchService runs;
    private HeronArticleProjectMapper articleProjects;
    private HeronProductionTaskMapper productions;
    private TopicFrozenSourceResolver frozenSources;
    private ArticleAutoProperties policy;

    @BeforeEach
    void setUp() {
        decisions = mock(TopicDecisionService.class);
        reservations = mock(TopicReservationService.class);
        topics = mock(HeronTopicMapper.class);
        projects = mock(ArticleProjectService.class);
        runs = mock(ArticleLaunchService.class);
        articleProjects = mock(HeronArticleProjectMapper.class);
        productions = mock(HeronProductionTaskMapper.class);
        frozenSources = mock(TopicFrozenSourceResolver.class);
        policy = new ArticleAutoProperties();
    }

    private TopicArticleLaunchService service() {
        return new TopicArticleLaunchService(decisions, reservations, topics, projects, runs,
            articleProjects, productions, frozenSources, policy);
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

    private static HeronTopic topic() {
        HeronTopic topic = new HeronTopic();
        topic.setId(2001L);
        topic.setTitle("冻结标题");
        return topic;
    }

    private void stubHappyPath(HeronTopicDecision decision, HeronArticleProject existing) {
        when(decisions.requireEligible(eq(1001L), any())).thenReturn(decision);
        when(topics.selectById(2001L)).thenReturn(topic());
        when(reservations.claimDecision(1001L, 1L)).thenReturn(reservation());
        when(frozenSources.firstHttps(2001L, 4001L))
            .thenReturn(new TopicSourceRef("NEWS", "src-1", "发布方", "https://example.com/a", 7001L));
        when(articleProjects.selectOne(any())).thenReturn(existing);
        when(projects.create(any(), any(), any(), any(), any(), any(), anyLong()))
            .thenReturn(project(6001L));
        when(runs.create(eq(6001L), any(ArticleLaunchService.Command.class), eq(1L)))
            .thenReturn(new ArticleLaunchService.Receipt(7001L, null, 6001L, "queued"));
        HeronProductionTask task = new HeronProductionTask();
        task.setId(7001L);
        when(productions.selectByProject(6001L)).thenReturn(List.of(task));
    }

    private static HeronTopicReservation reservation() {
        HeronTopicReservation reservation = new HeronTopicReservation();
        reservation.setId(5001L);
        reservation.setTopicId(2001L);
        reservation.setDecisionId(1001L);
        reservation.setStatus("ACTIVE");
        return reservation;
    }

    private static HeronArticleProject project(long id) {
        HeronArticleProject project = new HeronArticleProject();
        project.setId(id);
        project.setTopicDecisionId(1001L);
        project.setTopicReservationId(5001L);
        return project;
    }

    @Test
    @DisplayName("同一决策重复启动只建一个项目、只消费一次认领")
    void repeatLaunchReusesProjectAndConsumesOnce() {
        HeronTopicDecision decision = decision("ARTICLE", "article_line:article");
        stubHappyPath(decision, null);
        policy.setSources(Map.of(7001L, "article"));
        // 第二次反查命中已有项目
        when(articleProjects.selectOne(any())).thenReturn(null, project(6001L));

        TopicArticleLaunchService.Launch first = service().launch(1001L, null, 1L);
        TopicArticleLaunchService.Launch second = service().launch(1001L, null, 1L);

        assertEquals(6001L, first.projectId());
        assertEquals(7001L, first.runId());
        assertFalse(first.reused());
        assertEquals(6001L, second.projectId());
        assertEquals(7001L, second.runId());
        assertTrue(second.reused());
        verify(projects, org.mockito.Mockito.times(1)).create(any(), any(), any(), any(), any(), any(), anyLong());
        verify(runs, org.mockito.Mockito.times(1)).create(anyLong(), any(), anyLong());
        verify(reservations, org.mockito.Mockito.times(1)).claimDecision(1001L, 1L);
    }

    @Test
    @DisplayName("主题接入写的大写 RSS 来源类型按新闻启动")
    void legacyRssSourceTypeLaunchesAsNews() {
        HeronTopicDecision decision = decision("ARTICLE", "article_line:article");
        decision.setSourceType("RSS");
        stubHappyPath(decision, null);
        policy.setSources(Map.of(7001L, "article"));

        TopicArticleLaunchService.Launch launch = service().launch(1001L, null, 1L);

        assertEquals(7001L, launch.runId());
        ArgumentCaptor<ArticleLaunchService.Command> runCommand =
            ArgumentCaptor.forClass(ArticleLaunchService.Command.class);
        verify(runs).create(eq(6001L), runCommand.capture(), eq(1L));
        assertEquals("news", runCommand.getValue().normalizedSourceType());
    }

    @Test
    @DisplayName("VIDEO 决策不能走图文启动入口")
    void videoDecisionRejectedOnArticleEntry() {
        HeronTopicDecision decision = decision("VIDEO", "vibe_video:news");
        when(decisions.requireEligible(eq(1001L), any())).thenReturn(decision);

        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> service().launch(1001L, null, 1L));
        assertEquals("topic_launch_line_mismatch", ex.getCode());
        verify(projects, never()).create(any(), any(), any(), any(), any(), any(), anyLong());
    }

    @Test
    @DisplayName("决策路由键与图文产品线不一致必须拒绝")
    void routeMismatchRejected() {
        HeronTopicDecision decision = decision("ARTICLE", "vibe_video:news");
        when(decisions.requireEligible(eq(1001L), any())).thenReturn(decision);

        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> service().launch(1001L, null, 1L));
        assertEquals("topic_launch_route_mismatch", ex.getCode());
        verify(projects, never()).create(any(), any(), any(), any(), any(), any(), anyLong());
    }

    @Test
    @DisplayName("请求标题与冻结快照不一致必须拒绝，不能覆盖冻结证据")
    void requestTitleConflictRejected() {
        HeronTopicDecision decision = decision("ARTICLE", "article_line:article");
        stubHappyPath(decision, null);

        TopicArticleLaunchService.Command command =
            new TopicArticleLaunchService.Command("别的标题", null, "article", null, "tech", null, null);
        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> service().launch(1001L, command, 1L));
        assertEquals("topic_launch_request_conflict", ex.getCode());
        verify(projects, never()).create(any(), any(), any(), any(), any(), any(), anyLong());
        verify(runs, never()).create(anyLong(), any(), anyLong());
    }

    @Test
    @DisplayName("请求 URL 与冻结快照不一致必须拒绝")
    void requestUrlConflictRejected() {
        HeronTopicDecision decision = decision("ARTICLE", "article_line:article");
        stubHappyPath(decision, null);

        TopicArticleLaunchService.Command command =
            new TopicArticleLaunchService.Command(null, "https://other.example.com/x", "article", null, "tech", null, null);
        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> service().launch(1001L, command, 1L));
        assertEquals("topic_launch_request_conflict", ex.getCode());
        verify(projects, never()).create(any(), any(), any(), any(), any(), any(), anyLong());
    }

    @Test
    @DisplayName("请求与冻结值一致时通过，项目与 Run 落的是冻结值")
    void frozenValuesPersistedWhenRequestMatches() {
        HeronTopicDecision decision = decision("ARTICLE", "article_line:article");
        stubHappyPath(decision, null);

        TopicArticleLaunchService.Command command = new TopicArticleLaunchService.Command(
            "冻结标题", "https://example.com/a", "article", 7001L, "tech", "openverse", null);
        TopicArticleLaunchService.Launch launch = service().launch(1001L, command, 1L);

        assertFalse(launch.reused());
        assertEquals(6001L, launch.projectId());
        ArgumentCaptor<ArticleLaunchService.Command> runCommand =
            ArgumentCaptor.forClass(ArticleLaunchService.Command.class);
        verify(runs).create(eq(6001L), runCommand.capture(), eq(1L));
        ArticleLaunchService.Command input = runCommand.getValue();
        assertEquals("冻结标题", input.title());
        assertEquals("https://example.com/a", input.url());
        assertEquals(7001L, input.sourceId());
        assertEquals("tech", input.accountId());
    }

    @Test
    @DisplayName("冻结快照没有 HTTPS 正文来源：返回具名业务码，不泛化成下游 400")
    void missingFrozenHttpsSourceRejectsWithNamedCode() {
        HeronTopicDecision decision = decision("ARTICLE", "article_line:article");
        when(decisions.requireEligible(eq(1001L), any())).thenReturn(decision);
        when(topics.selectById(2001L)).thenReturn(topic());
        when(frozenSources.firstHttps(2001L, 4001L)).thenReturn(null);

        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> service().launch(1001L, null, 1L));
        assertEquals("topic_source_url_missing", ex.getCode());
        verify(reservations, never()).claimDecision(anyLong(), anyLong());
        verify(projects, never()).create(any(), any(), any(), any(), any(), any(), anyLong());
        verify(runs, never()).create(anyLong(), any(), anyLong());
    }

    @Test
    @DisplayName("请求与槽位都没给选择器：返回具名业务码，不把 null 传进执行期")
    void missingSelectorAndNoSlotDefaultRejectsWithNamedCode() {
        HeronTopicDecision decision = decision("ARTICLE", "article_line:article");
        stubHappyPath(decision, null);

        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> service().launch(1001L, null, 1L));
        assertEquals("topic_source_selector_missing", ex.getCode());
        verify(runs, never()).create(anyLong(), any(), anyLong());
    }

    @Test
    @DisplayName("请求缺选择器时用图文槽位配置的默认选择器补齐")
    void selectorFilledFromSlotDefaultWhenRequestOmits() {
        HeronTopicDecision decision = decision("ARTICLE", "article_line:article");
        stubHappyPath(decision, null);
        policy.setSources(Map.of(7001L, "article .article-content"));

        TopicArticleLaunchService.Launch launch = service().launch(1001L, null, 1L);

        assertEquals(6001L, launch.projectId());
        ArgumentCaptor<ArticleLaunchService.Command> runCommand =
            ArgumentCaptor.forClass(ArticleLaunchService.Command.class);
        verify(runs).create(eq(6001L), runCommand.capture(), eq(1L));
        ArticleLaunchService.Command input = runCommand.getValue();
        assertEquals("https://example.com/a", input.url());
        assertEquals("article .article-content", input.selector());
    }

    @Test
    @DisplayName("知识包来源：冻结条目进 Run 输入，条目为空才拒启动")
    void knowledgePackEntriesFrozenIntoRun() {
        HeronTopicDecision decision = decision("ARTICLE", "article_line:article");
        decision.setSourceType("KNOWLEDGE_PACK");
        when(decisions.requireEligible(eq(1001L), any())).thenReturn(decision);
        when(topics.selectById(2001L)).thenReturn(topic());
        when(frozenSources.firstOfType(2001L, 4001L, "knowledge_pack"))
            .thenReturn(new TopicSourceRef("knowledge_pack", "sleep-pack", "科普栏", null, null));
        when(frozenSources.knowledgeSelection(2001L, 4001L, "sleep-pack"))
            .thenReturn(new TopicFrozenSourceResolver.KnowledgeSelection(List.of("e1", "e2"), "commit-42"));
        when(reservations.claimDecision(1001L, 1L)).thenReturn(reservation());
        when(projects.create(any(), any(), any(), any(), any(), any(), anyLong())).thenReturn(project(6001L));
        when(runs.create(eq(6001L), any(ArticleLaunchService.Command.class), eq(1L)))
            .thenReturn(new ArticleLaunchService.Receipt(7001L, null, 6001L, "queued"));

        service().launch(1001L, null, 1L);

        ArgumentCaptor<ArticleLaunchService.Command> runCommand =
            ArgumentCaptor.forClass(ArticleLaunchService.Command.class);
        verify(runs).create(eq(6001L), runCommand.capture(), eq(1L));
        assertEquals(List.of("e1", "e2"), runCommand.getValue().entryIds());
    }

    @Test
    @DisplayName("知识包来源没有冻结条目：具名错误码拒启动，不把整包当证据")
    void knowledgePackWithoutEntriesRejectsWithNamedCode() {
        HeronTopicDecision decision = decision("ARTICLE", "article_line:article");
        decision.setSourceType("KNOWLEDGE_PACK");
        when(decisions.requireEligible(eq(1001L), any())).thenReturn(decision);
        when(topics.selectById(2001L)).thenReturn(topic());
        when(frozenSources.firstOfType(2001L, 4001L, "knowledge_pack"))
            .thenReturn(new TopicSourceRef("knowledge_pack", "sleep-pack", "科普栏", null, null));
        when(frozenSources.knowledgeSelection(2001L, 4001L, "sleep-pack"))
            .thenReturn(new TopicFrozenSourceResolver.KnowledgeSelection(List.of(), null));

        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> service().launch(1001L, null, 1L));
        assertEquals("topic_source_entries_missing", ex.getCode());
        verify(runs, never()).create(anyLong(), any(), anyLong());
    }

    @Test
    @DisplayName("请求显式给了选择器时以请求为准，槽位默认值不覆盖执行参数")
    void requestSelectorWinsOverSlotDefault() {
        HeronTopicDecision decision = decision("ARTICLE", "article_line:article");
        stubHappyPath(decision, null);
        policy.setSources(Map.of(7001L, "article .article-content"));

        TopicArticleLaunchService.Command command = new TopicArticleLaunchService.Command(
            null, null, "main .article", null, "tech", null, null);
        service().launch(1001L, command, 1L);

        ArgumentCaptor<ArticleLaunchService.Command> runCommand =
            ArgumentCaptor.forClass(ArticleLaunchService.Command.class);
        verify(runs).create(eq(6001L), runCommand.capture(), eq(1L));
        assertEquals("main .article", runCommand.getValue().selector());
    }
}
