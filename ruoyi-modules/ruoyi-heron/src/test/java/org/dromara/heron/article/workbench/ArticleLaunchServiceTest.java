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
    private final ArticleLaunchService service = new ArticleLaunchService(tasks, projects, projectService, runTasks,
        mock(org.dromara.heron.persistence.mapper.HeronRunTaskMapper.class),
        mock(org.dromara.heron.persistence.mapper.HeronArticleVersionMapper.class), mock(ArticleArtifactService.class));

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
