package org.dromara.heron.article.pipeline;

import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.publish.ArticleSandboxPublisherTest;
import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.config.properties.ArticleQualityProperties;
import org.dromara.heron.config.properties.ArticleClaimProperties;
import org.dromara.heron.config.properties.ArticlePipelineProperties;
import org.dromara.heron.article.workbench.ArticleArtifactService;
import org.dromara.heron.article.workbench.ArticleEvidenceService;
import org.dromara.heron.article.workbench.ArticleProjectService;
import org.dromara.heron.article.workbench.ArticleQualityReviewService;
import org.dromara.heron.article.workbench.ArticleReviewService;
import org.dromara.heron.article.workbench.ArticleStageCacheService;
import org.dromara.heron.article.workbench.ArticleVisualService;
import org.dromara.heron.article.claim.ArticleClaimAuditService;
import org.dromara.heron.intake.profile.AccountProfileService;
import org.dromara.heron.intake.research.ArticleResearchPackage;
import org.dromara.heron.intake.research.ResearchFetchService;
import org.dromara.heron.intake.research.ResearchOutcome;
import org.dromara.heron.intake.research.ResearchRef;
import org.dromara.heron.kernel.support.OpenAiModelClient;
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
import org.dromara.heron.persistence.mapper.HeronTopicReservationMapper;
import org.dromara.heron.intake.topic.TopicFrozenSourceResolver;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.dromara.heron.article.claim.ArticleClaimCompiler;
import org.dromara.heron.article.claim.ArticleClaimGate;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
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
class ArticleStageServiceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void planCacheHitDoesNotReadSourceArtifact() {
        var content = mock(ArticleAutoContent.class);
        var cache = mock(ArticleStageCacheService.class);
        when(cache.find(anyLong(), eq(ArticleStageService.NODE_PLAN), anyString(), anyString()))
            .thenReturn(Optional.of(new ArticleStageCacheService.Hit(9L, "{\"planArtifactId\":9}")));
        var service = service(content, cache);

        var result = service.executeStage(run(), ArticleStageService.NODE_PLAN,
            "{\"title\":\"标题\",\"selector\":\"正文\",\"accountId\":\"acct\",\"formatProfile\":\"standard\","
                + "\"formatProfileVersion\":\"article-format/2\",\"formatProfileHash\":\"\","
                + "\"sourceSha256\":\"" + "a".repeat(64) + "\",\"sourceArtifactId\":0,\"ownerId\":1}");

        assertThat(result.resultJson()).contains("planArtifactId");
        verifyNoInteractions(content);
    }

    @Test
    void draftCacheHitDoesNotReadPlanOrSource() {
        var content = mock(ArticleAutoContent.class);
        var cache = mock(ArticleStageCacheService.class);
        when(cache.find(anyLong(), eq(ArticleStageService.NODE_DRAFT), anyString(), anyString()))
            .thenReturn(Optional.of(new ArticleStageCacheService.Hit(10L, "{\"draftArtifactId\":10}")));
        var service = service(content, cache);

        var result = service.executeStage(run(), ArticleStageService.NODE_DRAFT,
            "{\"planSha256\":\"" + "b".repeat(64) + "\",\"sourceSha256\":\"" + "a".repeat(64) + "\","
                + "\"planArtifactId\":0,\"sourceArtifactId\":0,\"accountId\":\"acct\","
                + "\"accountProfileHash\":\"c\",\"ownerId\":1}");

        assertThat(result.resultJson()).contains("draftArtifactId");
        verify(content).repairRounds();
        verifyNoMoreInteractions(content);
    }

    @Test
    void researchPreservesTheRunFormatForPlanning() {
        var content = mock(ArticleAutoContent.class);
        var cache = mock(ArticleStageCacheService.class);
        var artifacts = mock(ArticleArtifactService.class);
        var fetch = mock(ResearchFetchService.class);
        var format = ArticleFormatProfile.resolve("data-story");
        var ref = ResearchRef.dataset("fixture", "annual");
        var data = new ArticleResearchPackage.DataEntry("fixture", "2026-12-10", "annual", "次",
            "m6", "digest", "", minimalDatasetSnapshot());
        var pkg = ArticleResearchPackage.dataset(ref, "样本", data, List.of(), null);
        when(fetch.fetchFromInput(any())).thenReturn(new ResearchOutcome(pkg, null, List.of()));
        when(artifacts.storeText(anyLong(), any(), anyLong(), any(), anyString(), anyString(), anyString(), anyLong()))
            .thenReturn(artifact(91L), artifact(92L), artifact(93L));
        var service = service(content, cache, artifacts, mock(HeronProductionTaskMapper.class),
            mock(HeronArticleVersionMapper.class), mock(ArticleReviewService.class),
            mock(PlatformTransactionManager.class), new ArticleQualityProperties(), mock(ArticleQualityReviewService.class), fetch);
        var input = JSON.createObjectNode().put("formatProfile", format.id())
            .put("formatProfileVersion", format.version()).put("formatProfileHash", format.contentHash());

        var output = JSON.readTree(service.executeStage(run(), ArticleStageService.NODE_RESEARCH, input.toString()).resultJson());

        assertThat(output.path("formatProfile").asString()).isEqualTo(format.id());
        assertThat(output.path("sourceType").asString()).isEqualTo("dataset");
        assertThat(output.path("sourceArtifactId").asLong()).isEqualTo(91L);
        assertThat(output.path("corpusArtifactId").asLong()).isEqualTo(92L);
        assertThat(output.path("researchBriefArtifactId").asLong()).isEqualTo(93L);
    }

    @Test
    void planAcceptsDatasetSourceWithoutNewsGate() {
        var content = mock(ArticleAutoContent.class);
        var cache = mock(ArticleStageCacheService.class);
        var artifacts = mock(ArticleArtifactService.class);
        var format = ArticleFormatProfile.resolve("data-story");
        when(cache.find(anyLong(), eq(ArticleStageService.NODE_PLAN), anyString(), anyString())).thenReturn(Optional.empty());
        String evidence = "最新一期是2026 年，全球 6 级及以上地震次数为 138 次。";
        String corpusJson = ArticleSourceCorpus.single(
            new NewsArticleBody("https://earthquake.usgs.gov/fdsnws/event/1/", LocalDateTime.now(), evidence, "sha"),
            evidence).toJson().toString();
        when(artifacts.read(50L)).thenReturn(corpusJson.getBytes(StandardCharsets.UTF_8));
        when(artifacts.storeText(anyLong(), any(), anyLong(), any(), eq("PLAN"), anyString(), anyString(), anyLong()))
            .thenReturn(artifact(99L));
        var planNode = JSON.createObjectNode().put("category", "knowledge");
        when(content.planStage(anyString(), anyString(), anyString(), anyString(), anyString(), any(), eq(format), any(), any()))
            .thenReturn(new ArticleAutoContent.PlanStage(planNode, null, "acct", evidence, evidence, format));
        when(content.sourceForModel(anyString())).thenReturn(evidence);
        var service = service(content, cache, artifacts, mock(HeronProductionTaskMapper.class),
            mock(HeronArticleVersionMapper.class), mock(ArticleReviewService.class),
            mock(PlatformTransactionManager.class), new ArticleQualityProperties());
        var input = JSON.createObjectNode().put("title", "样本").put("sourceType", "dataset")
            .put("sourceArtifactId", 50L).put("corpusArtifactId", 50L)
            .put("sourceSha256", "a".repeat(64)).put("corpusSha256", "b".repeat(64))
            .put("formatProfile", format.id()).put("formatProfileVersion", format.version())
            .put("formatProfileHash", format.contentHash()).put("accountId", "acct").put("ownerId", 1);

        var output = JSON.readTree(service.executeStage(run(), ArticleStageService.NODE_PLAN, input.toString()).resultJson());

        assertThat(output.path("planArtifactId").asLong()).isEqualTo(99L);
        verify(content).planStage(eq("样本"), eq(evidence), anyString(), eq(""), eq("acct"), any(), eq(format), any(), any());
    }

    @Test
    void researchFreezesCrawl4aiBody() {
        var llm = mock(OpenAiModelClient.class);
        var content = new ArticleAutoContent(llm, null);
        var artifacts = mock(ArticleArtifactService.class);
        var fetch = mock(ResearchFetchService.class);
        String source = "可核对的正文内容。".repeat(50);
        String html = "<article id=\"heron-crawl4ai-body\" data-heron-fetch=\"crawl4ai\"><pre>"
            + source + "</pre></article>";
        var ref = ResearchRef.news("fixture", "https://example.com/article");
        var pkg = ArticleResearchPackage.news(ref, "样本", html, ArticleResearchPackage.BODY_FETCHED,
            null, null, List.of(), null);
        when(fetch.fetchFromInput(any())).thenReturn(new ResearchOutcome(pkg, null, List.of()));
        String brief = """
            {"confirmed_facts":[{"fact":"可核对的正文内容。","sources":[1]}],"conflicts":[],
            "new_information":[],"background":[],"inferences":[],"gaps":[]}""";
        when(llm.chatApproved(eq(run()), eq(ArticleStageService.NODE_RESEARCH), eq(ArticleAutoContent.MODEL),
            anyString(), anyString(), any())).thenReturn(brief).thenThrow(new HeronBusinessException(503, "model_failed", "失败"));
        when(artifacts.storeText(anyLong(), any(), anyLong(), any(), anyString(), anyString(), anyString(), anyLong()))
            .thenReturn(artifact(91L), artifact(92L), artifact(93L));
        var service = service(content, mock(ArticleStageCacheService.class), artifacts, mock(HeronProductionTaskMapper.class),
            mock(HeronArticleVersionMapper.class), mock(ArticleReviewService.class),
            mock(PlatformTransactionManager.class), new ArticleQualityProperties(), mock(ArticleQualityReviewService.class), fetch);
        var input = JSON.createObjectNode().put("title", "样本").put("selector", "#original-site-body");

        var output = JSON.readTree(service.executeStage(run(), ArticleStageService.NODE_RESEARCH, input.toString()).resultJson());

        assertThat(output.path("sourceArtifactId").asLong()).isEqualTo(91L);
        assertThat(output.path("corpusArtifactId").asLong()).isEqualTo(92L);
        var corpus = ArgumentCaptor.forClass(String.class);
        verify(artifacts).storeText(anyLong(), any(), anyLong(), any(), eq("RESEARCH_CORPUS"), corpus.capture(),
            anyString(), anyLong());
        assertThat(ArticleSourceCorpus.read(corpus.getValue()).text()).isEqualTo(source);

        // 同一工作线程上一次失败不能让下一次离线生成误记进原任务。
        assertThatThrownBy(() -> service.executeStage(run(), ArticleStageService.NODE_RESEARCH, input.toString()))
            .isInstanceOf(HeronBusinessException.class).hasMessage("失败");
        when(llm.chatWithoutUsage(anyString(), anyString(), eq(ArticleAutoContent.MODEL), any())).thenReturn(brief);
        assertThat(content.researchBriefStage(source, 1)).contains("可核对的正文内容");
    }

    @Test
    void visualKeepsFrozenProfileAndOnlyReusesSameRunAndLineage() {
        var content = mock(ArticleAutoContent.class);
        var cache = mock(ArticleStageCacheService.class);
        var artifacts = mock(ArticleArtifactService.class);
        var service = service(content, cache, artifacts, mock(HeronProductionTaskMapper.class),
            mock(HeronArticleVersionMapper.class), mock(ArticleReviewService.class),
            mock(PlatformTransactionManager.class), new ArticleQualityProperties());
        Map<String, ArticleStageCacheService.Hit> hits = new HashMap<>();
        when(cache.find(anyLong(), eq(ArticleStageService.NODE_VISUAL), anyString(), anyString()))
            .thenAnswer(call -> Optional.ofNullable(hits.get(call.getArgument(2, String.class))));
        when(cache.put(anyLong(), eq(ArticleStageService.NODE_VISUAL), anyString(), anyString(), anyLong(), anyString(), anyLong()))
            .thenAnswer(call -> {
                var hit = new ArticleStageCacheService.Hit(call.getArgument(4, Long.class), call.getArgument(5, String.class));
                hits.put(call.getArgument(2, String.class), hit);
                return hit;
            });
        when(content.visualStage(any(), eq("fixture"))).thenReturn(Map.of());
        when(artifacts.read(21L)).thenReturn("{}".getBytes(StandardCharsets.UTF_8));
        when(artifacts.read(22L)).thenReturn("{}".getBytes(StandardCharsets.UTF_8));
        when(artifacts.storeText(anyLong(), any(), anyLong(), any(), eq("VISUAL"), anyString(), anyString(), anyLong()))
            .thenReturn(artifact(91L), artifact(92L), artifact(93L));
        var input = JSON.createObjectNode().put("accountProfileVersion", "current").put("accountProfileHash", "profile-sha")
            .put("provider", "fixture").put("draftSha256", "same-bytes").put("draftArtifactId", 21L).put("planArtifactId", 11L);
        var first = service.executeStage(run(), ArticleStageService.NODE_VISUAL, input.toString());
        var retry = service.executeStage(run(), ArticleStageService.NODE_VISUAL, input.toString());
        var nextRun = new ProductionRunVo(3L, ProductionBizType.article_line, 2L, 0L, 1, "token", "{}", true);
        var second = service.executeStage(nextRun, ArticleStageService.NODE_VISUAL, input.toString());
        var third = service.executeStage(nextRun, ArticleStageService.NODE_VISUAL,
            input.deepCopy().put("draftArtifactId", 22L).put("planArtifactId", 12L).toString());

        assertThat(retry.resultJson()).isEqualTo(first.resultJson());
        var firstOutput = JSON.readTree(first.resultJson());
        assertThat(firstOutput.path("accountProfileVersion").asString()).isEqualTo("current");
        assertThat(firstOutput.path("accountProfileHash").asString()).isEqualTo("profile-sha");
        assertThat(firstOutput.path("visualArtifactId").asLong()).isEqualTo(91L);
        var secondOutput = JSON.readTree(second.resultJson());
        assertThat(secondOutput.path("accountProfileVersion").asString()).isEqualTo("current");
        assertThat(secondOutput.path("accountProfileHash").asString()).isEqualTo("profile-sha");
        assertThat(secondOutput.path("visualArtifactId").asLong()).isEqualTo(92L);
        var thirdOutput = JSON.readTree(third.resultJson());
        assertThat(thirdOutput.path("visualArtifactId").asLong()).isEqualTo(93L);
        assertThat(thirdOutput.path("planArtifactId").asLong()).isEqualTo(12L);
        assertThat(thirdOutput.path("draftArtifactId").asLong()).isEqualTo(22L);
    }

    @Test
    void auditCannotLoseAProfileFrozenInThePlanAfterAnOlderVisualStage() {
        var content = mock(ArticleAutoContent.class);
        var cache = mock(ArticleStageCacheService.class);
        var artifacts = mock(ArticleArtifactService.class);
        var service = service(content, cache, artifacts, mock(HeronProductionTaskMapper.class),
            mock(HeronArticleVersionMapper.class), mock(ArticleReviewService.class),
            mock(PlatformTransactionManager.class), new ArticleQualityProperties());
        when(artifacts.read(11L)).thenReturn("{\"account_profile_version\":\"current\",\"account_profile_hash\":\"profile-sha\"}"
            .getBytes(StandardCharsets.UTF_8));
        when(artifacts.read(21L)).thenReturn("{}".getBytes(StandardCharsets.UTF_8));
        when(artifacts.read(91L)).thenReturn("{}".getBytes(StandardCharsets.UTF_8));
        var input = JSON.createObjectNode().put("accountId", "acct")
            .put("planArtifactId", 11L).put("draftArtifactId", 21L).put("visualArtifactId", 91L);

        assertThatThrownBy(() -> service.executeStage(run(), ArticleStageService.NODE_AUDIT, input.toString()))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("冻结账号画像不存在")
            .hasMessageContaining("acct@current");
        verify(content, never()).auditStage(anyString(), any(), any(), any(), anyMap(), anyString(), anyList());
    }

    @Test
    void freezeRetryReusesOnlyAReadableOriginalBundle() throws Exception {
        byte[] archive = ArticleSandboxPublisherTest.fixture(true, true, "a".repeat(64));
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
        version.setContentSha256("a".repeat(64));
        var bundle = new HeronArticleArtifact();
        bundle.setId(99L);
        bundle.setTaskId(1L);
        bundle.setVersionId(77L);
        bundle.setSha256(DigestUtil.sha256Hex(archive));
        var decision = new ArticleReviewService.QualityDecision(
            77L, "a".repeat(64), "PASS", "PASS", "PASS", "UNCALIBRATED", "PENDING", "PASS", true,
            true, true, "STRICT", false);
        when(productions.selectOne(any())).thenReturn(task);
        when(versions.selectById(77L)).thenReturn(version);
        when(artifacts.requireRunBundle(77L, 1L)).thenReturn(bundle);
        when(artifacts.read(99L)).thenReturn(archive);
        when(reviews.decision(77L)).thenReturn(decision);

        var service = service(content, cache, artifacts, productions, versions, reviews, tx,
            new ArticleQualityProperties());

        var result = service.executeStage(run(), ArticleStageService.NODE_FREEZE, "{\"ownerId\":1}");

        assertThat(result.resultJson())
            .contains("\"versionId\":77")
            .contains("\"workId\":88")
            .contains("\"bundleSha256\":\"" + bundle.getSha256() + "\"")
            .contains("\"reused\":true");
        verify(versions, never()).insert(any(HeronArticleVersion.class));
        verifyNoInteractions(content, cache);

        // 原包不存在、属于其他 Run 或与版本指纹不符时，恢复必须失败，不能再声明成功。
        org.mockito.Mockito.doThrow(new HeronBusinessException(409, "article_bundle_missing", "缺少包"))
            .when(artifacts).requireRunBundle(77L, 1L);
        assertThatThrownBy(() -> service.executeStage(run(), ArticleStageService.NODE_FREEZE, "{\"ownerId\":1}"))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("缺少包");
        org.mockito.Mockito.doReturn(bundle).when(artifacts).requireRunBundle(77L, 1L);
        when(artifacts.read(99L)).thenReturn("不是同一份包".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> service.executeStage(run(), ArticleStageService.NODE_FREEZE, "{\"ownerId\":1}"))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("沙箱提交包校验");
    }

    @Test
    void auditCacheKeyChangesWhenQualityPolicyChanges() {
        var content = mock(ArticleAutoContent.class);
        var cache = mock(ArticleStageCacheService.class);
        when(cache.find(anyLong(), eq(ArticleStageService.NODE_AUDIT), anyString(), anyString()))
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

        first.executeStage(run(), ArticleStageService.NODE_AUDIT, input);
        second.executeStage(run(), ArticleStageService.NODE_AUDIT, input);

        var hashes = ArgumentCaptor.forClass(String.class);
        verify(cache, times(2)).find(anyLong(), eq(ArticleStageService.NODE_AUDIT), anyString(), hashes.capture());
        assertThat(hashes.getAllValues()).doesNotHaveDuplicates();
    }

    @Test
    void unknownStageIsRejected() {
        var service = service(mock(ArticleAutoContent.class), mock(ArticleStageCacheService.class));

        assertThatThrownBy(() -> service.executeStage(run(), "content.generate.v9", "{}"))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("未知图文阶段");
    }

    private static HeronArticleArtifact artifact(long id) {
        var artifact = new HeronArticleArtifact();
        artifact.setId(id);
        return artifact;
    }

    private static ProductionRunVo run() {
        return new ProductionRunVo(1L, ProductionBizType.article_line, 2L, 0L, 1, "token", "{}", true);
    }

    private static ArticleStageService service(ArticleAutoContent content, ArticleStageCacheService cache) {
        return service(content, cache, mock(ArticleArtifactService.class), mock(HeronProductionTaskMapper.class),
            mock(HeronArticleVersionMapper.class), mock(ArticleReviewService.class),
            mock(PlatformTransactionManager.class), new ArticleQualityProperties());
    }

    private static ArticleStageService service(ArticleAutoContent content, ArticleStageCacheService cache,
                                                 ArticleArtifactService artifacts,
                                                 HeronProductionTaskMapper productions,
                                                 HeronArticleVersionMapper versions,
                                                 ArticleReviewService reviews,
                                                 PlatformTransactionManager tx,
                                                 ArticleQualityProperties quality) {
        return service(content, cache, artifacts, productions, versions, reviews, tx, quality,
            mock(ArticleQualityReviewService.class));
    }

    private static ArticleStageService service(ArticleAutoContent content, ArticleStageCacheService cache,
                                                 ArticleArtifactService artifacts,
                                                 HeronProductionTaskMapper productions,
                                                 HeronArticleVersionMapper versions,
                                                 ArticleReviewService reviews,
                                                 PlatformTransactionManager tx,
                                                 ArticleQualityProperties quality,
                                                 ArticleQualityReviewService qualityReview) {
        return service(content, cache, artifacts, productions, versions, reviews, tx, quality, qualityReview,
            mock(ResearchFetchService.class));
    }

    private static ArticleStageService service(ArticleAutoContent content, ArticleStageCacheService cache,
                                                 ArticleArtifactService artifacts,
                                                 HeronProductionTaskMapper productions,
                                                 HeronArticleVersionMapper versions,
                                                 ArticleReviewService reviews,
                                                 PlatformTransactionManager tx,
                                                 ArticleQualityProperties quality,
                                                 ArticleQualityReviewService qualityReview,
                                                 ResearchFetchService fetch) {
        return new ArticleStageService(
            fetch,
            mock(org.dromara.heron.intake.source.ArticleResearchBodyFetcher.class),
            content,
            mock(ArticleBundleService.class),
            artifacts,
            mock(ArticleEvidenceService.class),
            mock(ArticleVisualService.class),
            reviews,
            qualityReview,
            mock(ArticleProjectService.class),
            mock(ArticleClaimAuditService.class),
            mock(HeronArticleWorkMapper.class),
            versions,
            mock(HeronArticleProjectMapper.class),
            productions,
            tx,
            mock(AccountProfileService.class),
            cache,
            new ArticlePipelineProperties(),
            quality,
            new ArticleClaimProperties(),
            mock(HeronTopicReservationMapper.class),
            mock(TopicFrozenSourceResolver.class));
    }

    @Test
    void incompleteSemanticReviewIsRetryableWithoutReplayingContentAudit() {
        String article = "{\"title\":\"标题\",\"cover_asset_id\":\"1\",\"paragraphs\":[{\"text\":\"正文\"}]}";
        String contentSha = DigestUtil.sha256Hex(article);
        var compiled = new ArticleClaimCompiler().compile("https://example.test/a", "正文".repeat(200), JSON.readTree(article),
            JSON.createObjectNode().put("ending_question", ""), new ArticleClaimGate.Options(1, 10000, 1, 99, 1));
        var document = compiled.document();
        var snapshot = compiled.snapshotJson();
        var audit = compiled.auditJson();
        String checkpoint = "{\"documentArtifactId\":11,\"snapshotArtifactId\":12,\"auditArtifactId\":13,"
            + "\"contentSha256\":\"" + contentSha + "\",\"snapshotSha256\":\"" + DigestUtil.sha256Hex(snapshot.toString())
            + "\",\"auditSha256\":\"" + DigestUtil.sha256Hex(audit.toString()) + "\"}";
        var content = mock(ArticleAutoContent.class);
        var cache = mock(ArticleStageCacheService.class);
        var artifacts = mock(ArticleArtifactService.class);
        var qualityReview = mock(ArticleQualityReviewService.class);
        var semantic = JSON.createObjectNode().put("available", true).put("complete", false).put("status", "PARTIAL_REVIEW");
        semantic.putArray("claims");
        var failed = new ArticleQualityReviewService.Result(true, "z-ai/glm-5.3-flash", "v1", java.util.List.of(), false,
            java.util.List.of("第 1 批失败"), false, 1, 0, 1, 1, false, semantic);
        when(cache.find(anyLong(), eq("quality.audit.content"), anyString(), anyString()))
            .thenReturn(Optional.of(new ArticleStageCacheService.Hit(11L, checkpoint)));
        when(artifacts.read(11L)).thenReturn(article.getBytes(StandardCharsets.UTF_8));
        when(artifacts.read(12L)).thenReturn(snapshot.toString().getBytes(StandardCharsets.UTF_8));
        when(artifacts.read(13L)).thenReturn(audit.toString().getBytes(StandardCharsets.UTF_8));
        var semanticArtifact = new HeronArticleArtifact();
        semanticArtifact.setId(14L);
        when(artifacts.storeText(anyLong(), any(), anyLong(), any(), eq("SEMANTIC"), anyString(), anyString(), anyLong()))
            .thenReturn(semanticArtifact);
        when(qualityReview.review(any(), any(), any(), any())).thenReturn(failed);
        var service = service(content, cache, artifacts, mock(HeronProductionTaskMapper.class),
            mock(HeronArticleVersionMapper.class), mock(ArticleReviewService.class),
            mock(PlatformTransactionManager.class), new ArticleQualityProperties(), qualityReview);

        assertThatThrownBy(() -> service.executeStage(run(), ArticleStageService.NODE_AUDIT, auditInput()))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("独立语义复核闸")
            .hasMessageContaining("1 个批次未完成");

        verify(cache, never()).put(anyLong(), eq(ArticleStageService.NODE_AUDIT), anyString(), anyString(),
            anyLong(), anyString(), anyLong());
        verify(content, never()).auditStage(anyString(), any(), any(), any(), anyMap(), anyString(), anyList());
    }

    @Test
    void stageOutputCarriesBothImageChainsToLaterNodes() {
        var input = JSON.createObjectNode().put("title", "标题").put("sourceType", "news")
            .put("provider", "pixabay,commons,openverse")
            .put("knowledgeProvider", "commons,openverse,pixabay");

        var out = ArticleStageSupport.base(input);

        assertThat(out.path("provider").asString()).isEqualTo("pixabay,commons,openverse");
        assertThat(out.path("knowledgeProvider").asString()).isEqualTo("commons,openverse,pixabay");
    }

    private static String auditInput() {
        return "{\"title\":\"标题\",\"sourceType\":\"news\",\"accountId\":\"acct\","
            + "\"planSha256\":\"" + "b".repeat(64) + "\",\"draftSha256\":\"" + "c".repeat(64)
            + "\",\"visualSha256\":\"" + "d".repeat(64) + "\",\"accountProfileHash\":\"\",\"ownerId\":1}";
    }

    private static String minimalDatasetSnapshot() {
        ObjectNode s = JSON.createObjectNode();
        s.put("contract", "dataset/1");
        s.put("source_key", "usgs-m6-ytd");
        s.put("source_name", "USGS 地震目录");
        s.put("source_url", "https://earthquake.usgs.gov/fdsnws/event/1/");
        s.put("retrieved_at", "2026-12-14T06:00:00Z");
        s.putObject("license").put("attribution", "来源：USGS 地震目录");
        s.putObject("metric").put("key", "m6").put("label", "全球 6 级及以上地震次数").put("unit", "次").put("precision", 0);
        s.put("cadence", "annual");
        s.put("shape", "wide");
        s.put("data_sha256", "fixture-digest");
        ArrayNode rows = s.putArray("rows");
        rows.addArray().add("2025").add(160);
        rows.addArray().add("2026").add(138);
        return s.toString();
    }
}
