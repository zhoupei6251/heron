package org.dromara.heron.kernel.execution;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.mybatis.core.mapper.LambdaCrudChainWrapper;
import org.dromara.heron.article.pipeline.ArticleProductionDomain;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.kernel.run.ArticleRunProjectAccessResolver;
import org.dromara.heron.kernel.run.RunProjectAccessRouter;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronRunTaskMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ArticleRunRetryTest {

    private final HeronArticleProjectMapper projects = mock(HeronArticleProjectMapper.class);
    private final HeronProductionTaskMapper runs = mock(HeronProductionTaskMapper.class);
    private final HeronRunTaskMapper tasks = mock(HeronRunTaskMapper.class);
    private final HeronAccessService access = mock(HeronAccessService.class);
    private final HeronArticleProject project = new HeronArticleProject();
    private final HeronProductionTask run = new HeronProductionTask();
    private final ArticleRunProjectAccessResolver resolver = new ArticleRunProjectAccessResolver(projects, access, runs);
    private final RunTaskServiceImpl service = new RunTaskServiceImpl(tasks, null, null, null, runs, null,
        new RunProjectAccessRouter(List.of(resolver)));

    @BeforeEach
    void failedRun() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "production");
        TableInfoHelper.initTableInfo(assistant, HeronProductionTask.class);
        project.setId(1L);
        project.setStatus("FAILED");
        project.setCreateBy(2L);
        when(projects.selectById(1L)).thenReturn(project);
        when(projects.lockById(1L)).thenReturn(project);
        when(projects.updateById(project)).thenReturn(1);
        when(access.requireActor()).thenReturn(2L);
        run.setId(3L);
        run.setProjectId(1L);
        run.setBizId(1L);
        run.setBizType("article_line");
        run.setVersionId(3L);
        run.setStatus("failed");
        when(runs.selectById(3L)).thenReturn(run);
        when(runs.selectOne(any())).thenReturn(run);
        when(runs.lambda()).thenAnswer(call -> new LambdaCrudChainWrapper<>(runs));
        var task = new HeronRunTask();
        task.setId(4L);
        task.setRunId(3L);
        task.setProjectId(1L);
        task.setStatus("failed");
        task.setAttemptCount(1);
        task.setMaxAttempts(3);
        when(tasks.selectById(4L)).thenReturn(task);
        when(tasks.lockById(4L)).thenReturn(task);
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "RUNNING"})
    void reservesLatestFailedRunAndHandlesOldStuckProjects(String initial) {
        project.setStatus(initial);
        resolver.requireForRetry(run, "heron:articleProject:generate");
        assertEquals("RUNNING", project.getStatus());
        assertEquals(1L, project.getRevision());
        verify(projects).updateById(project);
    }

    @Test
    void projectPermissionPrecedesRunAndTaskWrites() {
        doThrow(new HeronAccessException()).when(access)
            .requireObject(2L, ProductionBizType.article_line, "heron:articleProject:generate");
        assertThrows(HeronAccessException.class, () -> service.retry(4L));
        verify(projects, never()).updateById(project);
        verify(runs, never()).lambda();
        verify(tasks, never()).lockById(4L);
    }

    @Test
    void refusesUnknownExternalOutcomeEvenIfTheStageWasCancelled() {
        run.setErrorCode("external_outcome_unknown");
        assertEquals("run_task_run_not_retryable", assertThrows(HeronBusinessException.class,
            () -> service.retry(4L)).getCode());
        verify(projects, never()).updateById(project);
    }

    @Test
    void completingAnAlreadyFrozenRunRestoresReviewWithoutReplacingItsVersion() {
        project.setStatus("REVIEW");
        project.setLatestVersionId(99L);
        run.setVersionId(99L);
        resolver.requireForRetry(run, "heron:articleProject:generate");
        assertEquals("RUNNING", project.getStatus());
        new ArticleProductionDomain(projects).complete(run, null);
        assertEquals("REVIEW", project.getStatus());
        assertEquals(99L, project.getLatestVersionId());
        verify(projects, times(2)).updateById(project);
    }

    @Test
    void rejectsOlderRunBeforeRequeue() {
        var latest = new HeronProductionTask();
        latest.setId(5L);
        latest.setStatus("running");
        when(runs.selectOne(any())).thenReturn(latest);
        assertEquals("article_retry_superseded", assertThrows(HeronBusinessException.class,
            () -> service.retry(4L)).getCode());
        verify(projects, never()).updateById(project);
        verify(runs, never()).lambda();
    }

    @Test
    void rejectsRetryAfterManualRevision() {
        project.setStatus("REVIEW");
        project.setLatestVersionId(99L);
        run.setVersionId(98L);
        assertEquals("article_retry_superseded", assertThrows(HeronBusinessException.class,
            () -> service.retry(4L)).getCode());
        verify(runs, never()).lambda();
    }
}
