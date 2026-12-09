package org.dromara.heron.content.article.application;

import org.dromara.heron.content.topic.TopicReservationService;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticleRunMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 启动锁必须走加锁查询，并在锁内复核项目归属。 */
class ArticleProjectServiceTest {

    private final HeronArticleProjectMapper projects = mock(HeronArticleProjectMapper.class);
    private final ArticleProjectService service = new ArticleProjectService(projects,
        mock(HeronArticleRunMapper.class), mock(HeronArticleVersionMapper.class),
        mock(TopicReservationService.class));

    @Test
    void lockForRunReadsThroughLockingQuery() {
        when(projects.lockById(7L)).thenReturn(project(7L, 2L));

        HeronArticleProject locked = service.lockForRun(7L, 2L, false);

        assertThat(locked.getId()).isEqualTo(7L);
        verify(projects).lockById(7L);
    }

    @Test
    void lockForRunRejectsForeignProjectAfterLocking() {
        when(projects.lockById(7L)).thenReturn(project(7L, 2L));

        assertThatThrownBy(() -> service.lockForRun(7L, 1L, false))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("图文项目不存在");
        verify(projects).lockById(7L);
    }

    private static HeronArticleProject project(long id, long owner) {
        HeronArticleProject project = new HeronArticleProject();
        project.setId(id);
        project.setCreateBy(owner);
        return project;
    }
}
