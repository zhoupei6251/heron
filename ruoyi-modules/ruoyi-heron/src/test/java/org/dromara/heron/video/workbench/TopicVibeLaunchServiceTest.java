package org.dromara.heron.video.workbench;

import org.dromara.heron.intake.topic.TopicSourceRef;
import org.dromara.heron.intake.topic.TopicReservationService;
import org.dromara.heron.intake.topic.TopicFrozenSourceResolver;
import org.dromara.heron.intake.topic.TopicDecisionService;
import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.video.script.VideoScriptModelAuthor;
import org.dromara.heron.intake.source.NewsSourceFetcher;
import org.dromara.heron.domain.EditorialSelection;
import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.domain.HeronTopicSource;
import org.dromara.heron.domain.HeronTopicDecision;
import org.dromara.heron.domain.HeronTopicReservation;
import org.dromara.heron.domain.HeronVideoProject;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.VideoWorkVo;
import org.dromara.heron.domain.vo.ProductionReceiptVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTopicMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSourceMapper;
import org.dromara.heron.persistence.mapper.HeronVideoProjectMapper;
import org.dromara.heron.video.pipeline.FrozenArticleService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.net.URI;
import java.time.LocalDateTime;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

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
    private VideoWorkServiceImpl newsWork;
    private IRunTaskService runTasks;
    private TopicFrozenSourceResolver frozenSources;
    private HeronTopicSourceMapper topicSources;

    @BeforeEach
    void setUp() {
        decisions = mock(TopicDecisionService.class);
        reservations = mock(TopicReservationService.class);
        topics = mock(HeronTopicMapper.class);
        candidates = mock(HeronNewsCandidateMapper.class);
        tasks = mock(HeronProductionTaskMapper.class);
        videoProjects = mock(HeronVideoProjectMapper.class);
        productions = mock(HeronProductionTaskMapper.class);
        newsWork = mock(VideoWorkServiceImpl.class);
        runTasks = mock(IRunTaskService.class);
        frozenSources = mock(TopicFrozenSourceResolver.class);
        topicSources = mock(HeronTopicSourceMapper.class);
    }

    private TopicVibeLaunchService service() {
        return new TopicVibeLaunchService(decisions, reservations, topics, candidates, tasks,
            videoProjects, productions, newsWork, runTasks, frozenSources, topicSources);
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
        HeronTopicSource fetched = new HeronTopicSource();
        fetched.setBodyStatus("FETCHED");
        when(topicSources.selectOne(any())).thenReturn(fetched);
        when(frozenSources.firstHttps(2001L, 4001L))
            .thenReturn(new TopicSourceRef("NEWS", "src-1", "发布方", "https://example.com/a", 7001L));
        when(videoProjects.selectOne(any())).thenReturn(existing);
        when(candidates.insert(any(HeronNewsCandidate.class))).thenReturn(1);

        VideoWorkVo work = new VideoWorkVo();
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

        assertFalse(first.reused());
        assertEquals(first.projectId(), second.projectId());
        assertEquals(9001L, first.runId());
        assertEquals(9001L, second.runId());
        assertTrue(second.reused());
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
        HeronTopicDecision decision = decision("ARTICLE", "article_line:article");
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

    @Test
    @DisplayName("冻结证据引用写证据条目 ID，不写候选 ID（匹配侧只认证据条目）")
    void selectionEvidenceIdsUseEvidenceEntryIdNotCandidateId() {
        HeronTopicDecision decision = decision("VIDEO", "vibe_video:news");
        stubHappyPath(decision, null);
        when(frozenSources.firstHttps(2001L, 4001L))
            .thenReturn(new TopicSourceRef("NEWS", "it-b-001", "发布方",
                "https://example.com/data/business-flow-q3", 7001L));

        ArgumentCaptor<EditorialSelection> selectionCaptor = ArgumentCaptor.forClass(EditorialSelection.class);
        service().launch(1001L, null, 1L);
        verify(newsWork).claimForAuto(selectionCaptor.capture(), eq(1L));

        assertEquals(List.of("it-b-001"), selectionCaptor.getValue().sourceEvidenceIds());
    }

    @Test
    @DisplayName("新闻写稿链路凭冻结证据越过 news_script_source 并真正调用 stub 模型")
    void newsScriptPathReachesStubModelWithFrozenEvidence() {
        HeronTopicDecision decision = decision("VIDEO", "vibe_video:news");
        stubHappyPath(decision, null);
        when(frozenSources.firstHttps(2001L, 4001L))
            .thenReturn(new TopicSourceRef("NEWS", "it-b-001", "发布方",
                "https://example.com/data/business-flow-q3", 7001L));

        ArgumentCaptor<EditorialSelection> selectionCaptor = ArgumentCaptor.forClass(EditorialSelection.class);
        ArgumentCaptor<HeronNewsCandidate> candidateCaptor = ArgumentCaptor.forClass(HeronNewsCandidate.class);
        service().launch(1001L, null, 1L);
        verify(newsWork).claimForAuto(selectionCaptor.capture(), eq(1L));
        verify(candidates).insert(candidateCaptor.capture());

        EditorialSelection selection = selectionCaptor.getValue();
        HeronNewsCandidate candidate = candidateCaptor.getValue();

        JsonMapper JSON = JsonMapper.builder().build();
        ObjectNode input = JSON.createObjectNode();
        input.put("title", "冻结标题");
        ObjectNode selectionNode = input.putObject("selection");
        selectionNode.set("sourceEvidenceIds", JSON.valueToTree(selection.sourceEvidenceIds()));
        JsonNode evidence = JSON.readTree(candidate.getEvidence());
        input.set("evidence", evidence);

        FrozenArticleService articles = new FrozenArticleService(null, new FakeFetcher());
        StubModelClient model = new StubModelClient(STORYBOARD_SCRIPT);
        VideoScriptModelAuthor author = new VideoScriptModelAuthor(model, articles,
            new HeronProductionProperties());

        ProductionRunVo run = new ProductionRunVo(0L, ProductionBizType.news_explainer, 0L, 0L,
            1, "token", input.toString());
        JsonNode script = JSON.readTree(author.author(run));

        assertEquals(1, model.calls);
        assertEquals("金价再创新高", script.path("title").asString());
    }

    private void stubResolved(HeronTopicDecision decision) {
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
        when(videoProjects.selectOne(any())).thenReturn(null);
        when(candidates.insert(any(HeronNewsCandidate.class))).thenReturn(1);
        VideoWorkVo work = new VideoWorkVo();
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
    @DisplayName("TREND 来源进入 TREND_INSIGHT，不再固定 NEWS_EXPLAINER，也不要求新闻正文 URL")
    void trendSourceRoutesToTrendInsight() {
        HeronTopicDecision decision = decision("VIDEO", "vibe_video:trend");
        decision.setSourceType("TREND");
        stubResolved(decision);
        when(frozenSources.firstOfType(2001L, 4001L, "trend"))
            .thenReturn(new TopicSourceRef("TREND", "frankfurter-audcny", "Frankfurter", null, null));

        ArgumentCaptor<EditorialSelection> selection = ArgumentCaptor.forClass(EditorialSelection.class);
        ArgumentCaptor<org.dromara.heron.domain.EditorialDecision> editorial =
            ArgumentCaptor.forClass(org.dromara.heron.domain.EditorialDecision.class);
        TopicVibeLaunchService.Launch launch = service().launch(1001L, null, 1L);

        verify(newsWork).claimForAuto(selection.capture(), eq(1L));
        verify(newsWork).generateForAuto(eq(8001L), any(), editorial.capture(), any(), any());
        assertEquals(EditorialSelection.TREND_INSIGHT, selection.getValue().line());
        assertEquals("frankfurter-audcny", selection.getValue().dataSourceKey());
        assertEquals(EditorialSelection.LineStyle.TREND, selection.getValue().templateId());
        assertEquals(EditorialSelection.TREND_INSIGHT, editorial.getValue().selectedLine());
        verify(frozenSources, never()).firstHttps(anyLong(), any());
        verify(topicSources, never()).selectOne(any());
        assertEquals(9001L, launch.runId());
    }

    @Test
    @DisplayName("KNOWLEDGE_PACK 来源进入 KNOWLEDGE_EXPLAINER，数据源键为知识包 id、证据为冻结条目")
    void knowledgeSourceRoutesToKnowledgeExplainer() {
        HeronTopicDecision decision = decision("VIDEO", "vibe_video:knowledge_pack");
        decision.setSourceType("KNOWLEDGE_PACK");
        stubResolved(decision);
        when(frozenSources.firstOfType(2001L, 4001L, "knowledge_pack")).thenReturn(
            new TopicSourceRef("KNOWLEDGE_PACK", "how-to-live-better", "知识包", null, null));
        when(frozenSources.knowledgeSelection(2001L, 4001L, "how-to-live-better"))
            .thenReturn(new TopicFrozenSourceResolver.KnowledgeSelection(List.of("e1", "e2"), "commit-1"));

        ArgumentCaptor<EditorialSelection> selection = ArgumentCaptor.forClass(EditorialSelection.class);
        ArgumentCaptor<HeronNewsCandidate> candidate = ArgumentCaptor.forClass(HeronNewsCandidate.class);
        service().launch(1001L, null, 1L);

        verify(newsWork).claimForAuto(selection.capture(), eq(1L));
        verify(candidates).insert(candidate.capture());
        assertEquals(EditorialSelection.KNOWLEDGE_EXPLAINER, selection.getValue().line());
        assertEquals("how-to-live-better", selection.getValue().dataSourceKey());
        assertEquals(List.of("e1", "e2"), selection.getValue().sourceEvidenceIds());
        assertEquals(EditorialSelection.LineStyle.KNOWLEDGE, selection.getValue().templateId());
        JsonNode evidence = JsonMapper.builder().build().readTree(candidate.getValue().getEvidence());
        assertEquals(2, evidence.path("items").size());
        assertEquals("e1", evidence.path("items").get(0).path("entryId").asString(""));
    }

    @Test
    @DisplayName("知识包没有选定条目时拒绝，不把整包当证据")
    void knowledgeWithoutEntriesRejected() {
        HeronTopicDecision decision = decision("VIDEO", "vibe_video:knowledge_pack");
        decision.setSourceType("KNOWLEDGE_PACK");
        stubResolved(decision);
        when(frozenSources.firstOfType(2001L, 4001L, "knowledge_pack")).thenReturn(
            new TopicSourceRef("KNOWLEDGE_PACK", "how-to-live-better", "知识包", null, null));
        when(frozenSources.knowledgeSelection(2001L, 4001L, "how-to-live-better"))
            .thenReturn(new TopicFrozenSourceResolver.KnowledgeSelection(List.of(), null));

        var ex = assertThrows(org.dromara.heron.domain.HeronBusinessException.class,
            () -> service().launch(1001L, null, 1L));
        assertEquals("topic_source_entries_missing", ex.getCode());
        verify(newsWork, never()).claimForAuto(any(), anyLong());
    }

    @Test
    @DisplayName("DATASET 来源映射 DATA_BOARD；缺少冻结故事时给具名闸，不误走 NEWS_EXPLAINER")
    void datasetWithoutStoryStopsAtStoryGateNotNewsRoute() {
        HeronTopicDecision decision = decision("VIDEO", "vibe_video:dataset");
        decision.setSourceType("DATASET");
        stubResolved(decision);
        when(frozenSources.firstOfType(2001L, 4001L, "dataset")).thenReturn(
            new TopicSourceRef("DATASET", "frankfurter-audcny", "Frankfurter", null, null));

        var ex = assertThrows(org.dromara.heron.domain.HeronBusinessException.class,
            () -> service().launch(1001L, null, 1L));
        assertEquals("topic_vibe_story_missing", ex.getCode());
        verify(videoProjects, never()).insert(any(HeronVideoProject.class));
        verify(newsWork, never()).claimForAuto(any(), anyLong());
        verify(candidates, never()).insert(any(HeronNewsCandidate.class));
    }

    @Test
    @DisplayName("DATASET 带冻结故事时进入 DATA_BOARD 并保留 story 与数据源键")
    void datasetWithFrozenStoryRoutesToDataBoard() {
        HeronTopicDecision decision = decision("VIDEO", "vibe_video:dataset");
        decision.setSourceType("DATASET");
        decision.setReasonJson("""
            {"videoSelection":{"dataSourceKey":"frankfurter-audcny","digest":true,"storyAngle":"金价新高",
              "story":{"schemaVersion":"story/1","narrative":"numeric_contrast","oneLine":"金价涨势超出常态",
                "protagonist":{"kind":"metric","label":"金价"},"tension":{"kind":"extreme","statement":"超出常态","evidenceRefs":["f1"]},
                "claims":[{"id":"c1","text":"涨幅扩大","kind":"fact","evidenceRefs":["f1"]}],
                "payoff":{"text":"继续观察斜率","evidenceRefs":["f1"]},
                "stakes":{"audience":"投资者","impact":"决策"},"assumptions":[],
                "basis":{"signalType":"DATA","sourceKind":"dataset"}}}}
            """);
        stubResolved(decision);
        when(frozenSources.firstOfType(2001L, 4001L, "dataset")).thenReturn(
            new TopicSourceRef("DATASET", "frankfurter-audcny", "Frankfurter", null, null));

        ArgumentCaptor<EditorialSelection> selection = ArgumentCaptor.forClass(EditorialSelection.class);
        service().launch(1001L, null, 1L);

        verify(newsWork).claimForAuto(selection.capture(), eq(1L));
        assertEquals(EditorialSelection.DATA_BOARD, selection.getValue().line());
        assertEquals("frankfurter-audcny", selection.getValue().dataSourceKey());
        assertTrue(selection.getValue().digest());
        assertEquals("金价新高", selection.getValue().storyAngle());
        assertEquals("numeric_contrast", selection.getValue().story().narrative());
    }

    @Test
    @DisplayName("人工指定题材与冻结来源类型不一致时拒绝，不能换用另一类证据")
    void explicitGenreMismatchRejected() {
        HeronTopicDecision decision = decision("VIDEO", "vibe_video:news");
        when(decisions.requireEligible(eq(1001L), any())).thenReturn(decision);
        HeronTopic topic = new HeronTopic();
        topic.setId(2001L);
        topic.setTitle("冻结标题");
        when(topics.selectById(2001L)).thenReturn(topic);

        TopicVibeLaunchService.Command command =
            new TopicVibeLaunchService.Command(null, null, null, "tech", "DATA_BOARD");
        var ex = assertThrows(org.dromara.heron.domain.HeronBusinessException.class,
            () -> service().launch(1001L, command, 1L));
        assertEquals("topic_vibe_genre_mismatch", ex.getCode());
        verify(videoProjects, never()).insert(any(HeronVideoProject.class));
    }

    private static final String STORYBOARD_SCRIPT = """
        {"title":"金价再创新高","closing":"先看后续证据。","source_name":"示例站","scenes":[
          {"scene_id":"scene_001","lead":"金价站上关键位","body":"最新收于四千美元。","duration_s":10,
           "scene_type":"headline","beat":"HOOK","on_screen_text":"关键位已站上"},
          {"scene_id":"scene_002","lead":"涨幅集中在下半年","body":"下半年累计抬升一百美元。","duration_s":10,
           "scene_type":"text","beat":"EVIDENCE","on_screen_text":"下半年抬升"},
          {"scene_id":"scene_003","lead":"拐点看下一期斜率","body":"本期数据暂不支持反转。","duration_s":10,
           "scene_type":"text","beat":"CONCLUSION","on_screen_text":"反转仍待证据"}]}
        """;

    private static final class FakeFetcher extends NewsSourceFetcher {
        private FakeFetcher() {
            super(null, null, null);
        }

        @Override
        public NewsArticleBody fetchArticle(URI url, boolean sameHost, int maxCodePoints) {
            return new NewsArticleBody(url.toString(), LocalDateTime.of(2026, 11, 12, 8, 0),
                "<html>正文</html>", "a".repeat(64));
        }
    }

    private static final class StubModelClient extends OpenAiModelClient {
        private final String reply;
        private int calls;

        private StubModelClient(String reply) {
            super(null, null, null);
            this.reply = reply;
        }

        @Override
        public String chat(ProductionRunVo run, String stage, String systemPrompt, String userPrompt) {
            calls++;
            return reply;
        }
    }

}
