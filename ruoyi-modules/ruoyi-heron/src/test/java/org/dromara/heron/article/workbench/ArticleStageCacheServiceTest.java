package org.dromara.heron.article.workbench;

import org.dromara.heron.config.properties.ArticlePipelineProperties;
import org.dromara.heron.domain.HeronArticleStageCache;
import org.dromara.heron.persistence.mapper.HeronArticleStageCacheMapper;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 阶段缓存只按输入 SHA + 配置 SHA 复用，不允许模糊命中。 */
class ArticleStageCacheServiceTest {

    @Test
    void cacheHitReturnsArtifactAndOutput() {
        var mapper = mock(HeronArticleStageCacheMapper.class);
        var row = new HeronArticleStageCache();
        row.setArtifactId(9L);
        row.setOutputJson("{\"planArtifactId\":9}");
        when(mapper.selectOne(any())).thenReturn(row);
        var service = new ArticleStageCacheService(mapper, new ArticlePipelineProperties());

        var hit = service.find(1L, "editorial.plan", "a".repeat(64), "b".repeat(64));
        assertThat(hit).isPresent();
        assertThat(hit.get().artifactId()).isEqualTo(9L);
        assertThat(hit.get().outputJson()).contains("planArtifactId");
    }

    @Test
    void disabledCacheNeverReadsOrWrites() {
        var mapper = mock(HeronArticleStageCacheMapper.class);
        var policy = new ArticlePipelineProperties();
        policy.setStageCacheEnabled(false);
        var service = new ArticleStageCacheService(mapper, policy);

        assertThat(service.find(1L, "editorial.plan", "a".repeat(64), "b".repeat(64))).isEmpty();
        assertThat(service.put(1L, "editorial.plan", "a".repeat(64), "b".repeat(64), 9L, "{}", 1L))
            .isEqualTo(new ArticleStageCacheService.Hit(9L, "{}"));
    }

    @Test
    void duplicateInsertFallsBackToExistingRow() {
        var mapper = mock(HeronArticleStageCacheMapper.class);
        var existing = new HeronArticleStageCache();
        existing.setArtifactId(7L);
        existing.setOutputJson("{\"existing\":true}");
        when(mapper.insert(any(HeronArticleStageCache.class))).thenThrow(new DuplicateKeyException("uk"));
        when(mapper.selectOne(any())).thenReturn(existing);
        var service = new ArticleStageCacheService(mapper, new ArticlePipelineProperties());

        var hit = service.put(1L, "draft.compose", "a".repeat(64), "b".repeat(64), 9L, "{}", 1L);
        assertThat(hit.artifactId()).isEqualTo(7L);
        assertThat(hit.outputJson()).contains("existing");
    }
}
