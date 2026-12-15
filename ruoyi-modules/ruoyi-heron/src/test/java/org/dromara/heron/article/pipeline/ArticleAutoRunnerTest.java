package org.dromara.heron.article.pipeline;

import org.dromara.heron.article.publish.ArticleSandboxPublisher;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.heron.config.properties.ArticleAutoProperties;
import org.dromara.heron.article.workbench.ArticlePublishAdmissionService;
import org.dromara.heron.article.publish.PublishLeaseService;
import org.dromara.heron.article.publish.account.PublishSessionService;
import org.dromara.heron.article.publish.toutiao.ArticlePublishService;
import org.dromara.heron.article.publish.toutiao.PublishDispatcher;
import org.dromara.heron.article.publish.toutiao.ToutiaoPublisher;
import org.dromara.heron.article.workbench.TopicArticleConsumer;
import org.dromara.heron.domain.HeronArticleAutoRun;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronArticleWork;
import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.HeronNewsSource;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.persistence.mapper.*;
import org.dromara.heron.intake.source.NewsSourceFetcher;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ArticleAutoRunnerTest {
    @Test
    void topicModeDispatchesFrozenDecisionAndBindsExecutionIds() throws Exception {
        var policy = new ArticleAutoProperties();
        policy.setEnabled(true);
        policy.setAccount("fixture");
        policy.setOwnerId(1);
        policy.setSources(Map.of(3L, "article"));
        var runs = mock(HeronArticleAutoRunMapper.class);
        var tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(runs.insert(any(HeronArticleAutoRun.class))).thenReturn(1);
        var patches = new ArrayList<HeronArticleAutoRun>();
        when(runs.update(any(HeronArticleAutoRun.class), any())).thenAnswer(call -> {
            patches.add(call.getArgument(0));
            return 1;
        });
        var consumer = mock(TopicArticleConsumer.class);
        when(consumer.enabled("fixture")).thenReturn(true);
        when(consumer.dispatch("fixture", 1L, policy.imageProviderChain(), policy.getSources()))
            .thenReturn(new TopicArticleConsumer.Dispatch(9L, 10L, 11L, 3L, "主题",
                "https://example.test/story", 100L, 200L, "FULL", java.util.List.of()));
        var runner = new ArticleAutoRunner(policy, runs, mock(HeronNewsCandidateMapper.class),
            mock(HeronNewsSourceMapper.class), mock(HeronArticleWorkMapper.class), mock(HeronArticleVersionMapper.class),
            mock(NewsSourceFetcher.class), mock(ArticleAutoContent.class), mock(ArticleBundleService.class),
            mock(ArticleSandboxPublisher.class), mock(ToutiaoPublisher.class), mock(PublishLeaseService.class), tx, null,
            mock(ArticlePublishAdmissionService.class), mock(ArticlePublishService.class), mock(PublishDispatcher.class),
            mock(PublishSessionService.class));
        var field = ArticleAutoRunner.class.getDeclaredField("topicConsumer");
        field.setAccessible(true);
        field.set(runner, consumer);

        runner.tick(LocalDateTime.of(2026, 12, 3, 4, 0));

        var queued = patches.stream().filter(row -> "topic_queued".equals(row.getStatus())).findFirst().orElseThrow();
        assertEquals(10L, queued.getExecutionRunId());
        assertEquals(11L, queued.getTopicReservationId());
        assertEquals(3L, queued.getSourceId());
        verify(consumer).dispatch("fixture", 1L, policy.imageProviderChain(), policy.getSources());
    }

    @Test
    void aDuplicateOrBusySlotDoesNotFetchOrCallThePublisher() {
        var policy = new ArticleAutoProperties();
        policy.setEnabled(true);
        policy.setAccount("test");
        policy.setOwnerId(1);
        policy.setSources(Map.of(3L, "article"));
        var runs = mock(HeronArticleAutoRunMapper.class);
        var candidates = mock(HeronNewsCandidateMapper.class);
        var worker = mock(ToutiaoPublisher.class);
        var tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(runs.insert(any(HeronArticleAutoRun.class))).thenThrow(new DuplicateKeyException("slot"));
        var runner = new ArticleAutoRunner(policy, runs, candidates, mock(HeronNewsSourceMapper.class),
            mock(HeronArticleWorkMapper.class), mock(HeronArticleVersionMapper.class), mock(NewsSourceFetcher.class),
            mock(ArticleAutoContent.class), mock(ArticleBundleService.class), mock(ArticleSandboxPublisher.class), worker, mock(PublishLeaseService.class), tx, null,
            mock(ArticlePublishAdmissionService.class), mock(ArticlePublishService.class), mock(PublishDispatcher.class),
            mock(PublishSessionService.class));
        runner.tick(LocalDateTime.of(2026,12,3,4,0));
        verifyNoInteractions(candidates, worker);
    }

    @Test
    void selectsAHotCandidateAndCommitsBeforeTheConfiguredLiveWorker() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "article-auto"), HeronArticleAutoRun.class);
        var policy = new ArticleAutoProperties();
        policy.setEnabled(true);
        policy.setLiveEnabled(true);
        policy.setAccount("fixture");
        policy.setOwnerId(1);
        policy.setSources(Map.of(3L, "article"));
        policy.setLiveSources(Set.of(3L));
        var runs = mock(HeronArticleAutoRunMapper.class);
        var candidates = mock(HeronNewsCandidateMapper.class);
        var sources = mock(HeronNewsSourceMapper.class);
        var works = mock(HeronArticleWorkMapper.class);
        var versions = mock(HeronArticleVersionMapper.class);
        var fetcher = mock(NewsSourceFetcher.class);
        var author = mock(ArticleAutoContent.class);
        var assembler = mock(ArticleBundleService.class);
        var sandbox = mock(ArticleSandboxPublisher.class);
        var publisher = mock(ToutiaoPublisher.class);
        var lease = mock(PublishLeaseService.class);
        var publishService = mock(ArticlePublishService.class);
        var attempt = new org.dromara.heron.domain.HeronArticlePublishAttempt();
        attempt.setId(55L);
        attempt.setNextAttemptAt(LocalDateTime.now().plusMinutes(3));
        when(publishService.prepareAuto(any(), anyLong())).thenReturn(attempt);
        var dispatcher = mock(PublishDispatcher.class);
        var sessions = mock(PublishSessionService.class);
        when(lease.isBusy("fixture")).thenReturn(false);
        when(lease.tryAcquire("fixture")).thenReturn("lease-token");
        var tx = mock(PlatformTransactionManager.class);
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        var candidate = new HeronNewsCandidate();
        candidate.setId(31L);
        candidate.setTitle("公开技术解读");
        candidate.setEvidence("{\"items\":[{\"sourceId\":3,\"manual\":false,\"topicOnly\":false,\"sourceUrl\":\"https://example.test/story\"}]}");
        var source = new HeronNewsSource();
        source.setEnabled("0");
        source.setAuto("0");
        when(sources.selectById(3L)).thenReturn(source);
        when(candidates.selectList(any())).thenReturn(List.of(candidate));
        when(runs.insert(any(HeronArticleAutoRun.class))).thenReturn(1);
        var stages = new ArrayList<String>();
        when(runs.update(any(HeronArticleAutoRun.class), any())).thenAnswer(call -> {
            HeronArticleAutoRun row = call.getArgument(0);
            if (row.getStatus() != null) stages.add(row.getStatus() + (row.getFailureReason() == null ? "" : ":" + row.getFailureReason()));
            return 1;
        });
        when(runs.selectList(any())).thenReturn(java.util.stream.LongStream.of(101, 102, 103).mapToObj(id -> {
            var trial = new HeronArticleAutoRun(); trial.setVersionId(id); return trial;
        }).toList());
        when(versions.selectCount(any())).thenReturn(3L);
        when(works.insert(any(HeronArticleWork.class))).thenAnswer(call -> {
            HeronArticleWork work = call.getArgument(0);
            when(works.lockById(work.getId())).thenReturn(work);
            return 1;
        });
        when(versions.insert(any(HeronArticleVersion.class))).thenReturn(1);
        var evidence = new NewsArticleBody("https://example.test/story", LocalDateTime.now(), "fixture", "a".repeat(64));
        when(fetcher.fetchArticle(URI.create(evidence.url()), true, ArticleAutoRunner.ARTICLE_MAX_HTML_CODE_POINTS)).thenReturn(evidence);
        var article = JsonMapper.shared().createObjectNode().put("title", "公开技术解读");
        when(author.generate("公开技术解读", evidence, "article", policy.imageProviderChain(),
            policy.imageProviderKnowledgeChain(), "fixture"))
            .thenReturn(new ArticleAutoContent.Result(article, Map.of(), "核验原文", JsonMapper.shared().createObjectNode()));
        when(assembler.build(eq(article), eq(Map.of()), any())).thenReturn(new byte[] {1, 2});
        when(publisher.submitBundle(any(), eq(article.toString()), eq(false))).thenAnswer(call -> {
            HeronArticleAutoRun run = call.getArgument(0);
            assertEquals("submitting", run.getStatus());
            assertEquals("submitting", stages.getLast());
            return new ToutiaoPublisher.Result("submitted", null, null, "{}");
        });
        var runner = new ArticleAutoRunner(policy, runs, candidates, sources, works, versions, fetcher, author, assembler, sandbox, publisher, lease, tx, null,
            mock(ArticlePublishAdmissionService.class), publishService, dispatcher, sessions);
        runner.tick(LocalDateTime.of(2026,12,3,4,0));
        assertEquals(List.of("failed:生产中断，未进入外部提交；不补发该槽位", "ready", "ready"), stages);
        verify(publishService).prepareAuto(any(), eq(1L));
        verify(publisher, never()).submitBundle(any(), any(), anyBoolean());
    }

    @Test
    void realAccountAndSourceNeedExplicitAdmissionAndThreeSandboxRuns() {
        var rules = new ArticleAutoProperties();
        rules.setLiveEnabled(true);
        rules.setLiveSources(Set.of(12L));
        assertFalse(ArticleAutoRunner.liveAllowed(rules, 13, 9));
        assertFalse(ArticleAutoRunner.liveAllowed(rules, 12, 2));
        assertTrue(ArticleAutoRunner.liveAllowed(rules, 12, 3));
        rules.setLiveEnabled(false);
        assertFalse(ArticleAutoRunner.liveAllowed(rules, 12, 9));
    }

    @Test
    void receiptMustBindAccountAndRejectNonPlatformUrls() {
        var run = new HeronArticleAutoRun();
        run.setId(123L);
        run.setAccount("test");
        run.setBundleSha256("a".repeat(64));
        var node = JsonMapper.shared().createObjectNode().put("attemptId", "123").put("account", "test")
            .put("bundleSha256", run.getBundleSha256()).put("status", "published").put("url", "https://www.toutiao.com/article/12345678/");
        assertEquals("published", ToutiaoPublisher.checked(run, node).status());
        node.put("url", "https://www.toutiao.com.evil.test/article/12345678/");
        assertThrows(org.dromara.heron.domain.HeronBusinessException.class, () -> ToutiaoPublisher.checked(run, node));
        node.put("status", "submitted").putNull("url").put("account", "other");
        assertThrows(org.dromara.heron.domain.HeronBusinessException.class, () -> ToutiaoPublisher.checked(run, node));
    }
}
