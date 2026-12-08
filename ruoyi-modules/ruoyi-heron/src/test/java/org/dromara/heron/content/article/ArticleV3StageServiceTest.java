package org.dromara.heron.content.article;

import org.dromara.heron.config.properties.ArticleQualityProperties;
import org.dromara.heron.config.properties.ArticleV2Properties;
import org.dromara.heron.config.properties.ArticleV3Properties;
import org.dromara.heron.content.article.application.ArticleArtifactService;
import org.dromara.heron.content.article.application.ArticleEvidenceService;
import org.dromara.heron.content.article.application.ArticleProjectService;
import org.dromara.heron.content.article.application.ArticleQualityReviewService;
import org.dromara.heron.content.article.application.ArticleReviewService;
import org.dromara.heron.content.article.application.ArticleStageCacheService;
import org.dromara.heron.content.article.application.ArticleVisualService;
import org.dromara.heron.content.article.v2.ArticleV2AuditService;
import org.dromara.heron.content.profile.AccountProfileService;
import org.dromara.heron.content.research.ResearchFetchService;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.dromara.heron.persistence.mapper.HeronArticleWorkMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 六阶段执行器的缓存短路与未知节点行为；不启动 Spring，也不访问数据库。 */
class ArticleV3StageServiceTest {

    @Test
    void planCacheHitDoesNotReadSourceArtifact() {
        var content = mock(ArticleAutoContent.class);
        var cache = mock(ArticleStageCacheService.class);
        when(cache.find(anyLong(), eq(ArticleV3StageService.NODE_PLAN), anyString(), anyString()))
            .thenReturn(Optional.of(new ArticleStageCacheService.Hit(9L, "{\"planArtifactId\":9}")));
        var service = service(content, cache);

        var result = service.executeStage(run(), ArticleV3StageService.NODE_PLAN,
            "{\"title\":\"标题\",\"selector\":\"正文\",\"accountId\":\"acct\","
                + "\"sourceSha256\":\"" + "a".repeat(64) + "\",\"sourceArtifactId\":0,\"ownerId\":1}");

        assertThat(result.resultJson()).contains("planArtifactId");
        verifyNoInteractions(content);
    }

    @Test
    void draftCacheHitDoesNotReadPlanOrSource() {
        var content = mock(ArticleAutoContent.class);
        var cache = mock(ArticleStageCacheService.class);
        when(cache.find(anyLong(), eq(ArticleV3StageService.NODE_DRAFT), anyString(), anyString()))
            .thenReturn(Optional.of(new ArticleStageCacheService.Hit(10L, "{\"draftArtifactId\":10}")));
        var service = service(content, cache);

        var result = service.executeStage(run(), ArticleV3StageService.NODE_DRAFT,
            "{\"planSha256\":\"" + "b".repeat(64) + "\",\"sourceSha256\":\"" + "a".repeat(64) + "\","
                + "\"planArtifactId\":0,\"sourceArtifactId\":0,\"accountId\":\"acct\","
                + "\"accountProfileHash\":\"c\",\"ownerId\":1}");

        assertThat(result.resultJson()).contains("draftArtifactId");
        verifyNoInteractions(content);
    }

    @Test
    void unknownStageIsRejected() {
        var service = service(mock(ArticleAutoContent.class), mock(ArticleStageCacheService.class));

        assertThatThrownBy(() -> service.executeStage(run(), "content.generate.v9", "{}"))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("未知图文阶段");
    }

    private static ProductionRunVo run() {
        return new ProductionRunVo(1L, ProductionBizType.article_v3, 2L, 0L, 1, "token", "{}", true);
    }

    private static ArticleV3StageService service(ArticleAutoContent content, ArticleStageCacheService cache) {
        return new ArticleV3StageService(
            mock(ResearchFetchService.class),
            content,
            mock(ArticleBundleService.class),
            mock(ArticleArtifactService.class),
            mock(ArticleEvidenceService.class),
            mock(ArticleVisualService.class),
            mock(ArticleReviewService.class),
            mock(ArticleQualityReviewService.class),
            mock(ArticleProjectService.class),
            mock(ArticleV2AuditService.class),
            mock(HeronArticleWorkMapper.class),
            mock(HeronArticleVersionMapper.class),
            mock(HeronArticleProjectMapper.class),
            mock(HeronProductionTaskMapper.class),
            mock(PlatformTransactionManager.class),
            mock(AccountProfileService.class),
            cache,
            new ArticleV3Properties(),
            new ArticleQualityProperties(),
            new ArticleV2Properties());
    }
}
