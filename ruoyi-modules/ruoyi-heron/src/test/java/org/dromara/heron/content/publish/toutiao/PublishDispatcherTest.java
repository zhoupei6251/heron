package org.dromara.heron.content.publish.toutiao;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.heron.config.properties.ArticleAutoProperties;
import org.dromara.heron.config.properties.ArticlePublishProperties;
import org.dromara.heron.content.article.application.ArticleArtifactService;
import org.dromara.heron.content.article.application.ArticlePublishAdmissionService;
import org.dromara.heron.content.article.v2.ArticleDocument;
import org.dromara.heron.content.publish.PublishLeaseService;
import org.dromara.heron.content.publish.account.PublishAccountService;
import org.dromara.heron.content.publish.account.PublishApprovalService;
import org.dromara.heron.content.publish.account.PublishSessionService;
import org.dromara.heron.domain.HeronArticleArtifact;
import org.dromara.heron.domain.HeronArticlePublishAttempt;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronPublishAccount;
import org.dromara.heron.domain.HeronPublishSession;
import org.dromara.heron.persistence.mapper.HeronArticleAutoRunMapper;
import org.dromara.heron.persistence.mapper.HeronArticlePublicationMapper;
import org.dromara.heron.persistence.mapper.HeronArticlePublishAttemptMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PublishDispatcherTest {

    static {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "publish-dispatcher"),
            HeronArticlePublishAttempt.class);
    }

    @Test
    void missingApprovalRejectsBeforeLeaseAndBrowser() {
        var fixture = fixture();
        org.mockito.Mockito.doThrow(new HeronBusinessException(403, "publish_approval_missing", "missing"))
            .when(fixture.approvals).requirePublishApproved("fixture");

        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> fixture.dispatcher.dispatch(1L, 9L));

        assertEquals("publish_approval_missing", error.getCode());
        verify(fixture.lease, never()).tryAcquire(any());
        verify(fixture.publisher, never()).submitDocument(anyLong(), any(), any(), any(), any(), eq(false));
    }

    @Test
    void preClickFailureOnManualIsTerminalSoItDoesNotSurprisePublishLater() {
        var fixture = fixture();
        when(fixture.publisher.submitDocument(1L, "fixture", fixture.attempt.getTitle(),
            fixture.attempt.getPayloadHash(), fixture.document, false))
            .thenThrow(new HeronBusinessException(409, "article_publish_images", "图片不足"));

        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> fixture.dispatcher.dispatch(1L, 9L));

        assertEquals("article_publish_images", error.getCode());
        ArgumentCaptor<HeronArticlePublishAttempt> patch = ArgumentCaptor.forClass(HeronArticlePublishAttempt.class);
        verify(fixture.attempts).updateById(patch.capture());
        assertEquals("FAILED", patch.getValue().getStatus());
        assertNull(patch.getValue().getNextAttemptAt());
        verify(fixture.publisher).submitDocument(1L, "fixture", fixture.attempt.getTitle(),
            fixture.attempt.getPayloadHash(), fixture.document, false);
    }

    @Test
    void unknownAfterClickIsNeverAutomaticallyRetried() {
        var fixture = fixture();
        when(fixture.publisher.submitDocument(anyLong(), any(), any(), any(), any(), eq(false)))
            .thenReturn(new ToutiaoPublisher.Result("unknown", null, "after_submit_uncertain", "{}"));
        when(fixture.attempts.selectById(1L)).thenReturn(fixture.attempt);

        fixture.dispatcher.dispatch(1L, 9L);

        ArgumentCaptor<HeronArticlePublishAttempt> patch = ArgumentCaptor.forClass(HeronArticlePublishAttempt.class);
        verify(fixture.attempts).updateById(patch.capture());
        assertEquals("UNKNOWN", patch.getValue().getStatus());
        assertNull(patch.getValue().getNextAttemptAt());
    }

    @Test
    void reconcileStillInspectsWhenLiveIsOff() {
        var fixture = fixture();
        fixture.policy.setLiveEnabled(false);
        fixture.attempt.setStatus("UNKNOWN");
        when(fixture.publisher.submitDocument(anyLong(), any(), any(), any(), any(), eq(true)))
            .thenReturn(new ToutiaoPublisher.Result("published", "https://www.toutiao.com/article/12345678/",
                null, "{}"));
        when(fixture.attempts.selectById(1L)).thenReturn(fixture.attempt);

        fixture.dispatcher.reconcile(1L, 9L);

        ArgumentCaptor<HeronArticlePublishAttempt> patch = ArgumentCaptor.forClass(HeronArticlePublishAttempt.class);
        verify(fixture.attempts).updateById(patch.capture());
        assertEquals("PUBLISHED", patch.getValue().getStatus());
        verify(fixture.publisher).submitDocument(anyLong(), any(), any(), any(), any(), eq(true));
    }

    private static Fixture fixture() {
        var attempts = mock(HeronArticlePublishAttemptMapper.class);
        var versions = mock(HeronArticleVersionMapper.class);
        var publisher = mock(ToutiaoPublisher.class);
        var lease = mock(PublishLeaseService.class);
        var accounts = mock(PublishAccountService.class);
        var approvals = mock(PublishApprovalService.class);
        var sessions = mock(PublishSessionService.class);
        var artifacts = mock(ArticleArtifactService.class);
        var policy = new ArticlePublishProperties();
        policy.setLiveEnabled(true);
        policy.setAllowedAccounts(Set.of("fixture"));
        var autoPolicy = new ArticleAutoProperties();
        var dispatcher = new PublishDispatcher(attempts, mock(HeronArticlePublicationMapper.class), versions,
            mock(HeronArticleAutoRunMapper.class), mock(ArticlePublishAdmissionService.class), artifacts,
            publisher, lease, accounts, approvals, sessions, policy, autoPolicy);

        String snapshot = snapshot();
        var document = ArticleDocument.fromLegacy(JsonMapper.shared().readTree(snapshot));
        var version = new HeronArticleVersion();
        version.setId(3L);
        version.setProjectId(2L);
        version.setContentSnapshot(snapshot);
        version.setContentSha256("a".repeat(64));
        when(versions.selectById(3L)).thenReturn(version);

        var attempt = new HeronArticlePublishAttempt();
        attempt.setId(1L);
        attempt.setProjectId(2L);
        attempt.setVersionId(3L);
        attempt.setAccountAlias("fixture");
        attempt.setChannel("MANUAL");
        attempt.setStatus("PREPARED");
        attempt.setTitle(document.title());
        attempt.setPayloadHash(ArticlePublishService.payloadHash(document, "fixture"));
        attempt.setAttempts(0);
        when(attempts.selectById(1L)).thenReturn(attempt);
        when(attempts.update(any(), any())).thenReturn(1);
        when(attempts.updateById(any(HeronArticlePublishAttempt.class))).thenReturn(1);
        when(lease.tryAcquire("fixture")).thenReturn("lease-token");
        when(accounts.requirePublishReady("fixture")).thenReturn(new HeronPublishAccount());
        when(accounts.requireInspectable("fixture")).thenReturn(new HeronPublishAccount());
        when(sessions.requireUsable("fixture", null)).thenReturn(new HeronPublishSession());
        when(artifacts.storeText(anyLong(), any(), any(), anyLong(), any(), any(), any(), anyLong()))
            .thenReturn(new HeronArticleArtifact());
        return new Fixture(dispatcher, attempts, versions, publisher, lease, accounts, approvals, sessions,
            artifacts, policy, attempt, document, snapshot);
    }

    private static String snapshot() {
        var article = JsonMapper.shared().createObjectNode().put("title", "测试标题").put("cover_asset_id", "1");
        article.putArray("paragraphs").addObject().put("text", "正文");
        return article.toString();
    }

    private record Fixture(PublishDispatcher dispatcher, HeronArticlePublishAttemptMapper attempts,
                           HeronArticleVersionMapper versions, ToutiaoPublisher publisher, PublishLeaseService lease,
                           PublishAccountService accounts, PublishApprovalService approvals,
                           PublishSessionService sessions, ArticleArtifactService artifacts,
                           ArticlePublishProperties policy, HeronArticlePublishAttempt attempt,
                           ArticleDocument document, String snapshot) {
    }
}
