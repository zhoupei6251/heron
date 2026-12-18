package org.dromara.heron.article.workbench;

import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.article.workbench.ArticleProjectService;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.intake.research.SourceType;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 启动闸：并发控制依赖“锁项目行后再看状态”，不能退回无锁的普通读取。
 *
 * <p>真正的行锁互斥由 MySQL 保证；这里验证启动服务确实走加锁入口，并在锁后读取到
 * RUNNING 时拒绝创建第二条 Run。真实数据库并发用例见 README 的验收清单。
 */
class ArticleLaunchServiceTest {

    private final HeronProductionTaskMapper tasks = mock(HeronProductionTaskMapper.class);
    private final HeronArticleProjectMapper projects = mock(HeronArticleProjectMapper.class);
    private final ArticleProjectService projectService = mock(ArticleProjectService.class);
    private final IRunTaskService runTasks = mock(IRunTaskService.class);
    private final org.dromara.heron.persistence.mapper.HeronRunTaskMapper stages =
        mock(org.dromara.heron.persistence.mapper.HeronRunTaskMapper.class);
    private final ArticleArtifactService artifacts = mock(ArticleArtifactService.class);
    private final ArticleLaunchService service = new ArticleLaunchService(tasks, projects, projectService, runTasks,
        stages, mock(org.dromara.heron.persistence.mapper.HeronArticleVersionMapper.class), artifacts);

    @Test
    void runningProjectIsRejectedAfterLockWithoutCreatingRun() {
        when(projectService.lockForRun(2L, 1L, false)).thenReturn(project(2L, "RUNNING", 1L));

        assertThatThrownBy(() -> service.create(2L, command(), 1L))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("已有 执行在途");

        verify(projectService).lockForRun(2L, 1L, false);
        verify(tasks, never()).insert(any(HeronProductionTask.class));
    }

    @Test
    void draftProjectCreatesRunAndMarksProjectRunning() {
        HeronArticleProject project = project(2L, "DRAFT", 1L);
        when(projectService.lockForRun(2L, 1L, false)).thenReturn(project);
        when(tasks.insert(any(HeronProductionTask.class))).thenReturn(1);

        var receipt = service.create(2L, command(), 1L);

        assertThat(receipt.projectId()).isEqualTo(2L);
        assertThat(receipt.status()).isEqualTo("queued");
        ArgumentCaptor<HeronProductionTask> task = ArgumentCaptor.forClass(HeronProductionTask.class);
        verify(tasks).insert(task.capture());
        verify(runTasks).planPipelineTask(task.getValue());
        assertThat(task.getValue().getInputSnapshot()).contains("\"projectId\":2");
        verify(projects).updateById(project);
        assertThat(project.getStatus()).isEqualTo("RUNNING");
    }

    @Test
    void createDoesNotReadProjectThroughUnlockedGetter() {
        when(projectService.lockForRun(2L, 1L, false)).thenReturn(project(2L, "DRAFT", 1L));
        when(tasks.insert(any(HeronProductionTask.class))).thenReturn(1);

        service.create(2L, command(), 1L);

        verify(projectService, never()).get(anyLong(), anyLong(), eq(false));
    }

    @Test
    void datasetCommandFreezesEvidenceKeyInsteadOfUrlAndSelector() {
        when(projectService.lockForRun(2L, 1L, false)).thenReturn(project(2L, "DRAFT", 1L));
        when(tasks.insert(any(HeronProductionTask.class))).thenReturn(1);

        service.create(2L, command().withEvidence(SourceType.DATASET, "fx_usd_cny"), 1L);

        ArgumentCaptor<HeronProductionTask> task = ArgumentCaptor.forClass(HeronProductionTask.class);
        verify(tasks).insert(task.capture());
        assertThat(task.getValue().getInputSnapshot())
            .contains("\"sourceType\":\"dataset\"")
            .contains("\"datasetId\":\"fx_usd_cny\"")
            .doesNotContain("\"packageId\"");
    }

    /** 数据集/趋势来源可以没有 URL：非新闻来源的引用地址为空时不能空指针，仍要建成 Run。 */
    @Test
    void nonNewsCommandWithoutUrlCreatesRun() {
        when(projectService.lockForRun(2L, 1L, false)).thenReturn(project(2L, "DRAFT", 1L));
        when(tasks.insert(any(HeronProductionTask.class))).thenReturn(1);
        var noUrl = new ArticleLaunchService.Command("同一标题", null, null, null, "fixture", null, null)
            .withEvidence(SourceType.DATASET, "fx_usd_cny");

        var receipt = service.create(2L, noUrl, 1L);

        assertThat(receipt.status()).isEqualTo("queued");
        ArgumentCaptor<HeronProductionTask> task = ArgumentCaptor.forClass(HeronProductionTask.class);
        verify(tasks).insert(task.capture());
        assertThat(task.getValue().getInputSnapshot())
            .contains("\"datasetId\":\"fx_usd_cny\"")
            .contains("\"formatProfile\":\"data-story\"")
            .contains("\"formatSource\":\"selector\"")
            .contains("\"url\":\"\"");
    }

    /** 非新闻来源给了 URL 就必须是 HTTPS，非法地址不带到执行期。 */
    @Test
    void nonNewsCommandWithNonHttpsUrlIsRejected() {
        when(projectService.lockForRun(2L, 1L, false)).thenReturn(project(2L, "DRAFT", 1L));

        assertThatThrownBy(() -> service.create(2L, new ArticleLaunchService.Command("同一标题",
            "ftp://example.com/a", null, null, "fixture", null, null)
            .withEvidence(SourceType.DATASET, "fx_usd_cny"), 1L))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("HTTPS");
        verify(tasks, never()).insert(any(HeronProductionTask.class));
    }

    @Test
    void knowledgePackCommandFreezesSelectedEntries() {
        when(projectService.lockForRun(2L, 1L, false)).thenReturn(project(2L, "DRAFT", 1L));
        when(tasks.insert(any(HeronProductionTask.class))).thenReturn(1);

        service.create(2L, command().withEvidence(SourceType.KNOWLEDGE_PACK, "sleep-pack")
            .withEntryIds(java.util.List.of("e1", "e2"), "commit-42"), 1L);

        ArgumentCaptor<HeronProductionTask> task = ArgumentCaptor.forClass(HeronProductionTask.class);
        verify(tasks).insert(task.capture());
        assertThat(task.getValue().getInputSnapshot())
            .contains("\"packageId\":\"sleep-pack\"")
            .contains("\"entryIds\":[\"e1\",\"e2\"]")
            .contains("\"version\":\"commit-42\"");
    }

    /** 整包不能当证据：没有选定条目就在建 Run 前拒绝，不把决定留到执行期。 */
    @Test
    void knowledgePackWithoutEntriesIsRejectedBeforeRun() {
        when(projectService.lockForRun(2L, 1L, false)).thenReturn(project(2L, "DRAFT", 1L));

        assertThatThrownBy(() -> service.create(2L,
            command().withEvidence(SourceType.KNOWLEDGE_PACK, "sleep-pack"), 1L))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("知识包取证缺少选定条目");
        verify(tasks, never()).insert(any(HeronProductionTask.class));
    }

    @Test
    void intentIsFrozenOnlyWhenProvided() {
        when(projectService.lockForRun(2L, 1L, false)).thenReturn(project(2L, "DRAFT", 1L));
        when(tasks.insert(any(HeronProductionTask.class))).thenReturn(1);

        service.create(2L, command().withIntent("讲清涨价到底落在谁身上"), 1L);

        ArgumentCaptor<HeronProductionTask> task = ArgumentCaptor.forClass(HeronProductionTask.class);
        verify(tasks).insert(task.capture());
        assertThat(task.getValue().getInputSnapshot()).contains("\"intent\":\"讲清涨价到底落在谁身上\"");
    }

    @Test
    void intentIsAbsentWhenBlank() {
        when(projectService.lockForRun(2L, 1L, false)).thenReturn(project(2L, "DRAFT", 1L));
        when(tasks.insert(any(HeronProductionTask.class))).thenReturn(1);

        service.create(2L, command().withIntent("  "), 1L);

        ArgumentCaptor<HeronProductionTask> task = ArgumentCaptor.forClass(HeronProductionTask.class);
        verify(tasks).insert(task.capture());
        assertThat(task.getValue().getInputSnapshot()).doesNotContain("\"intent\"");
    }

    @Test
    void explicitTopicOverridesAutoRoutingAndIsFrozen() {
        when(projectService.lockForRun(2L, 1L, false)).thenReturn(project(2L, "DRAFT", 1L));
        when(tasks.insert(any(HeronProductionTask.class))).thenReturn(1);

        service.create(2L, command().withTopic("comparison"), 1L);

        ArgumentCaptor<HeronProductionTask> task = ArgumentCaptor.forClass(HeronProductionTask.class);
        verify(tasks).insert(task.capture());
        assertThat(task.getValue().getInputSnapshot())
            .contains("\"topic\":\"COMPARISON\"")
            .contains("\"topicSource\":\"explicit\"");
    }

    @Test
    void blankTopicIsAutoRoutedAndFrozen() {
        when(projectService.lockForRun(2L, 1L, false)).thenReturn(project(2L, "DRAFT", 1L));
        when(tasks.insert(any(HeronProductionTask.class))).thenReturn(1);

        service.create(2L, command().withIntent("这个设置怎么操作"), 1L);

        ArgumentCaptor<HeronProductionTask> task = ArgumentCaptor.forClass(HeronProductionTask.class);
        verify(tasks).insert(task.capture());
        assertThat(task.getValue().getInputSnapshot())
            .contains("\"topic\":\"PRACTICAL_GUIDE\"")
            .contains("\"topicSource\":\"auto\"");
    }

    @Test
    void unknownExplicitTopicIsRejectedBeforeRun() {
        when(projectService.lockForRun(2L, 1L, false)).thenReturn(project(2L, "DRAFT", 1L));

        assertThatThrownBy(() -> service.create(2L, command().withTopic("NO_SUCH_TOPIC"), 1L))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("未登记的图文题材");
        verify(tasks, never()).insert(any(HeronProductionTask.class));
    }

    @Test
    void nonNewsCommandWithoutEvidenceKeyIsRejectedBeforeRun() {
        when(projectService.lockForRun(2L, 1L, false)).thenReturn(project(2L, "DRAFT", 1L));

        assertThatThrownBy(() -> service.create(2L, command().withEvidence(SourceType.TREND, " "), 1L))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("证据定位");
        verify(tasks, never()).insert(any(HeronProductionTask.class));
    }

    @Test
    void resumeReusesVerifiedFrozenStagesAndRequestsMinimalRevision() {
        long projectId = 2L;
        long sourceRunId = 10L;
        when(projectService.lockForRun(projectId, 1L, false)).thenReturn(project(projectId, "FAILED", 1L));
        when(tasks.insert(any(HeronProductionTask.class))).thenReturn(1);
        stubResumeSource(projectId, sourceRunId);

        var receipt = service.resume(projectId, sourceRunId, true, 1L);

        assertThat(receipt.status()).isEqualTo("queued");
        ArgumentCaptor<HeronProductionTask> task = ArgumentCaptor.forClass(HeronProductionTask.class);
        verify(tasks).insert(task.capture());
        assertThat(task.getValue().getInputSnapshot())
            .contains("\"reviseDraft\":true")
            .contains("\"research.fetch\"")
            .contains("\"editorial.plan\"")
            .contains("\"draft.compose\"")
            .contains("\"visual.acquire\"")
            .contains("\"planArtifactId\":104");
        verify(runTasks).planPipelineTask(task.getValue());
    }

    @Test
    void resumeRejectsTamperedFrozenDraftBeforeCreatingRun() {
        long projectId = 2L;
        long sourceRunId = 10L;
        when(projectService.lockForRun(projectId, 1L, false)).thenReturn(project(projectId, "FAILED", 1L));
        stubResumeSource(projectId, sourceRunId);
        when(artifacts.read(105L)).thenReturn("tampered".getBytes(java.nio.charset.StandardCharsets.UTF_8));

        assertThatThrownBy(() -> service.resume(projectId, sourceRunId, true, 1L))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("SHA-256 不匹配");
        verify(tasks, never()).insert(any(HeronProductionTask.class));
    }

    private void stubResumeSource(long projectId, long sourceRunId) {
        HeronProductionTask source = new HeronProductionTask();
        source.setId(sourceRunId);
        source.setBizType("article_line");
        source.setProjectType("ARTICLE");
        source.setBizId(projectId);
        source.setProjectId(projectId);
        source.setStatus("failed");
        source.setInputSnapshot("{\"projectId\":2,\"title\":\"同一标题\",\"url\":\"https://example.com/a\","
            + "\"selector\":\"article .body\",\"sourceId\":0,\"topic\":\"EXPLAINER\",\"ownerId\":1}");
        when(tasks.selectById(sourceRunId)).thenReturn(source);

        String sourceSha = stubArtifact(101L, "RAW_SOURCE", "source-bytes");
        String corpusSha = stubArtifact(102L, "RESEARCH_CORPUS", "corpus-bytes");
        String briefSha = stubArtifact(103L, "RESEARCH_BRIEF", "brief-bytes");
        String planSha = stubArtifact(104L, "PLAN", "plan-bytes");
        String draftSha = stubArtifact(105L, "DRAFT", "draft-bytes");
        String visualSha = stubArtifact(106L, "VISUAL", "visual-bytes");

        stage(sourceRunId, "research.fetch", "{\"sourceType\":\"news\",\"sourceUrl\":\"https://example.com/a\","
            + "\"sourceSha256\":\"" + sourceSha + "\",\"sourceArtifactId\":101,\"corpusArtifactId\":102,"
            + "\"researchBriefArtifactId\":103,\"researchBriefSha256\":\"" + briefSha + "\"}");
        stage(sourceRunId, "editorial.plan", "{\"planArtifactId\":104,\"planSha256\":\"" + planSha + "\","
            + "\"researchBriefArtifactId\":103}");
        stage(sourceRunId, "draft.compose", "{\"draftArtifactId\":105,\"draftSha256\":\"" + draftSha + "\","
            + "\"planArtifactId\":104,\"planSha256\":\"" + planSha + "\",\"sourceArtifactId\":101}");
        stage(sourceRunId, "visual.acquire", "{\"visualArtifactId\":106,\"visualSha256\":\"" + visualSha + "\","
            + "\"draftArtifactId\":105,\"draftSha256\":\"" + draftSha + "\",\"planArtifactId\":104,"
            + "\"planSha256\":\"" + planSha + "\"}");
    }

    private String stubArtifact(long id, String kind, String content) {
        byte[] bytes = content.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String sha = cn.hutool.crypto.digest.DigestUtil.sha256Hex(bytes);
        org.dromara.heron.domain.HeronArticleArtifact artifact = new org.dromara.heron.domain.HeronArticleArtifact();
        artifact.setId(id);
        artifact.setProjectId(2L);
        artifact.setKind(kind);
        artifact.setSha256(sha);
        artifact.setStatus("AVAILABLE");
        when(artifacts.get(id)).thenReturn(artifact);
        when(artifacts.read(id)).thenReturn(bytes);
        return sha;
    }

    private void stage(long runId, String nodeKey, String output) {
        org.dromara.heron.domain.HeronRunTask stage = new org.dromara.heron.domain.HeronRunTask();
        stage.setRunId(runId);
        stage.setNodeKey(nodeKey);
        stage.setStatus("succeeded");
        stage.setOutputSnapshot(output);
        when(stages.byRunNode(runId, nodeKey)).thenReturn(stage);
    }

    private static ArticleLaunchService.Command command() {
        return new ArticleLaunchService.Command("同一标题", "https://example.com/a", "article .body",
            3L, "fixture", null, null);
    }

    private static HeronArticleProject project(long id, String status, long owner) {
        HeronArticleProject project = new HeronArticleProject();
        project.setId(id);
        project.setStatus(status);
        project.setCreateBy(owner);
        project.setAccountId("fixture");
        project.setTitle("同一标题");
        project.setRevision(0L);
        return project;
    }
}
