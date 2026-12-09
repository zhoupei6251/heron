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
import org.dromara.heron.domain.HeronArticleArtifact;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.dromara.heron.persistence.mapper.HeronArticleWorkMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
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
        verify(content).repairRounds();
        verifyNoMoreInteractions(content);
    }

    @Test
    void freezeRetryReusesVersionRecordedOnTask() {
        var content = mock(ArticleAutoContent.class);
        var cache = mock(ArticleStageCacheService.class);
        var artifacts = mock(ArticleArtifactService.class);
        var productions = mock(HeronProductionTaskMapper.class);
        var versions = mock(HeronArticleVersionMapper.class);
        var reviews = mock(ArticleReviewService.class);
        var tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        var task = new HeronProductionTask();
        task.setId(1L);
        task.setVersionId(77L);
        var version = new HeronArticleVersion();
        version.setId(77L);
        version.setWorkId(88L);
        var bundle = new HeronArticleArtifact();
        bundle.setId(99L);
        bundle.setSha256("f".repeat(64));
        var decision = new ArticleReviewService.QualityDecision(
            77L, "a".repeat(64), "PASS", "PASS", "PASS", "UNCALIBRATED", "PENDING", "PASS", true,
            true, true, "STRICT", false);
        when(productions.selectOne(any())).thenReturn(task);
        when(versions.selectById(77L)).thenReturn(version);
        when(artifacts.latest(77L, "RENDER")).thenReturn(bundle);
        when(reviews.decision(77L)).thenReturn(decision);

        var service = service(content, cache, artifacts, productions, versions, reviews, tx,
            new ArticleQualityProperties());

        var result = service.executeStage(run(), ArticleV3StageService.NODE_FREEZE, "{\"ownerId\":1}");

        assertThat(result.resultJson())
            .contains("\"versionId\":77")
            .contains("\"workId\":88")
            .contains("\"reused\":true");
        verify(versions, never()).insert(any(HeronArticleVersion.class));
        verifyNoInteractions(content, cache);
    }

    @Test
    void auditCacheKeyChangesWhenQualityPolicyChanges() {
        var content = mock(ArticleAutoContent.class);
        var cache = mock(ArticleStageCacheService.class);
        when(cache.find(anyLong(), eq(ArticleV3StageService.NODE_AUDIT), anyString(), anyString()))
            .thenReturn(Optional.of(new ArticleStageCacheService.Hit(9L, "{\"finalStatus\":\"PASS\"}")));
        var strict = new ArticleQualityProperties();
        strict.setSemanticBatchSize(20);
        var loose = new ArticleQualityProperties();
        loose.setSemanticBatchSize(10);

        var first = service(content, cache, mock(ArticleArtifactService.class),
            mock(HeronProductionTaskMapper.class), mock(HeronArticleVersionMapper.class),
            mock(ArticleReviewService.class), mock(PlatformTransactionManager.class), strict);
        var second = service(content, cache, mock(ArticleArtifactService.class),
            mock(HeronProductionTaskMapper.class), mock(HeronArticleVersionMapper.class),
            mock(ArticleReviewService.class), mock(PlatformTransactionManager.class), loose);
        String input = "{\"title\":\"标题\",\"sourceType\":\"news\",\"accountId\":\"acct\","
            + "\"planSha256\":\"" + "b".repeat(64) + "\",\"draftSha256\":\"" + "c".repeat(64)
            + "\",\"visualSha256\":\"" + "d".repeat(64) + "\",\"accountProfileHash\":\"\",\"ownerId\":1}";

        first.executeStage(run(), ArticleV3StageService.NODE_AUDIT, input);
        second.executeStage(run(), ArticleV3StageService.NODE_AUDIT, input);

        var hashes = ArgumentCaptor.forClass(String.class);
        verify(cache, times(2)).find(anyLong(), eq(ArticleV3StageService.NODE_AUDIT), anyString(), hashes.capture());
        assertThat(hashes.getAllValues()).doesNotHaveDuplicates();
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
        return service(content, cache, mock(ArticleArtifactService.class), mock(HeronProductionTaskMapper.class),
            mock(HeronArticleVersionMapper.class), mock(ArticleReviewService.class),
            mock(PlatformTransactionManager.class), new ArticleQualityProperties());
    }

    private static ArticleV3StageService service(ArticleAutoContent content, ArticleStageCacheService cache,
                                                 ArticleArtifactService artifacts,
                                                 HeronProductionTaskMapper productions,
                                                 HeronArticleVersionMapper versions,
                                                 ArticleReviewService reviews,
                                                 PlatformTransactionManager tx,
                                                 ArticleQualityProperties quality) {
        return new ArticleV3StageService(
            mock(ResearchFetchService.class),
            mock(org.dromara.heron.content.source.NewsSourceFetcher.class),
            content,
            mock(ArticleBundleService.class),
            artifacts,
            mock(ArticleEvidenceService.class),
            mock(ArticleVisualService.class),
            reviews,
            mock(ArticleQualityReviewService.class),
            mock(ArticleProjectService.class),
            mock(ArticleV2AuditService.class),
            mock(HeronArticleWorkMapper.class),
            versions,
            mock(HeronArticleProjectMapper.class),
            productions,
            tx,
            mock(AccountProfileService.class),
            cache,
            new ArticleV3Properties(),
            quality,
            new ArticleV2Properties());
    }
}
