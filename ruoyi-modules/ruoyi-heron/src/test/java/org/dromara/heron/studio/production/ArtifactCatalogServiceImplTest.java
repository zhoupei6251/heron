package org.dromara.heron.studio.production;

import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArtifactMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronVideoProjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 图文产物目录必须按 ARTICLE 归属校验，不能再用视频项目表硬编码。 */
class ArtifactCatalogServiceImplTest {

    @Test
    void listsArticleProjectWithArticlePermission() {
        var artifacts = mock(HeronArtifactMapper.class);
        var videos = mock(HeronVideoProjectMapper.class);
        var articles = mock(HeronArticleProjectMapper.class);
        var productions = mock(HeronProductionTaskMapper.class);
        var access = mock(HeronAccessService.class);
        var project = new HeronArticleProject();
        project.setId(10L);
        project.setCreateBy(7L);
        when(articles.selectById(10L)).thenReturn(project);
        when(artifacts.selectByProject(10L, "ARTICLE")).thenReturn(List.of());
        var service = new ArtifactCatalogServiceImpl(artifacts, videos, articles, productions, access);

        service.listByProject(10L, "ARTICLE");

        verify(access).requireObject(7L, org.dromara.heron.domain.enums.ProductionBizType.article_v3,
            "heron:articleProject:query");
    }
}
