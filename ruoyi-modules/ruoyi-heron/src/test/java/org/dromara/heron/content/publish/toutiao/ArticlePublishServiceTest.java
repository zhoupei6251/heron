package org.dromara.heron.content.publish.toutiao;

import org.dromara.heron.config.properties.ArticlePublishProperties;
import org.dromara.heron.content.article.application.ArticleArtifactService;
import org.dromara.heron.content.article.application.ArticlePublishAdmissionService;
import org.dromara.heron.content.publish.account.PublishSessionService;
import org.dromara.heron.domain.HeronArticleAutoRun;
import org.dromara.heron.domain.HeronArticlePublishAttempt;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticlePublicationMapper;
import org.dromara.heron.persistence.mapper.HeronArticlePublishAttemptMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ArticlePublishServiceTest {

    @Test
    void submitAndReconcileDelegateToTheSingleDispatcher() {
        var dispatcher = mock(PublishDispatcher.class);
        var service = service(mock(HeronArticlePublishAttemptMapper.class), mock(HeronArticleVersionMapper.class),
            mock(PublishSessionService.class), dispatcher);
        var attempt = new HeronArticlePublishAttempt();
        attempt.setId(1L);
        attempt.setStatus("PREPARED");
        when(dispatcher.dispatch(1L, 9L)).thenReturn(attempt);
        when(dispatcher.reconcile(1L, 9L)).thenReturn(attempt);

        assertEquals("PREPARED", service.submit(1L, 9L).getStatus());
        assertEquals("PREPARED", service.reconcile(1L, 9L).getStatus());
        verify(dispatcher).dispatch(1L, 9L);
        verify(dispatcher).reconcile(1L, 9L);
    }

    @Test
    void prepareAutoRejectsLegacyVersionWithoutV2Project() {
        var versions = mock(HeronArticleVersionMapper.class);
        var version = new HeronArticleVersion();
        version.setId(3L);
        version.setProjectId(null);
        when(versions.selectById(3L)).thenReturn(version);
        var service = service(mock(HeronArticlePublishAttemptMapper.class), versions,
            mock(PublishSessionService.class), mock(PublishDispatcher.class));
        var run = new HeronArticleAutoRun();
        run.setId(10L);
        run.setVersionId(3L);
        run.setAccount("fixture");

        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> service.prepareAuto(run, 1L));
        assertEquals("article_publish_project", error.getCode());
    }

    @Test
    void prepareAutoUsesCurrentSessionGeneration() {
        var attempts = mock(HeronArticlePublishAttemptMapper.class);
        var versions = mock(HeronArticleVersionMapper.class);
        var admission = mock(ArticlePublishAdmissionService.class);
        var artifacts = mock(ArticleArtifactService.class);
        var sessions = mock(PublishSessionService.class);
        var service = new ArticlePublishService(attempts, mock(HeronArticlePublicationMapper.class), versions,
            mock(HeronArticleProjectMapper.class), admission, artifacts, sessions, mock(PublishDispatcher.class),
            new ArticlePublishProperties());
        var version = new HeronArticleVersion();
        version.setId(3L);
        version.setProjectId(2L);
        version.setContentSnapshot(articleSnapshot());
        version.setContentSha256("a".repeat(64));
        when(versions.selectById(3L)).thenReturn(version);
        when(attempts.selectOne(any())).thenReturn(null);
        when(sessions.generation("fixture")).thenReturn(7);
        when(artifacts.storeText(anyLong(), any(), any(), anyLong(), any(), any(), any(), anyLong()))
            .thenReturn(new org.dromara.heron.domain.HeronArticleArtifact());
        when(attempts.insert(any(HeronArticlePublishAttempt.class))).thenReturn(1);
        var run = new HeronArticleAutoRun();
        run.setId(10L);
        run.setVersionId(3L);
        run.setAccount("fixture");
        run.setBundleSha256("b".repeat(64));

        var attempt = service.prepareAuto(run, 1L);

        assertEquals("AUTO", attempt.getChannel());
        assertEquals(7, attempt.getSessionGeneration());
        assertEquals(run.getBundleSha256(), attempt.getBundleSha256());
        assertEquals("PREPARED", attempt.getStatus());
    }

    private static ArticlePublishService service(HeronArticlePublishAttemptMapper attempts,
                                                 HeronArticleVersionMapper versions,
                                                 PublishSessionService sessions, PublishDispatcher dispatcher) {
        return new ArticlePublishService(attempts, mock(HeronArticlePublicationMapper.class), versions,
            mock(HeronArticleProjectMapper.class), mock(ArticlePublishAdmissionService.class),
            mock(ArticleArtifactService.class), sessions, dispatcher, new ArticlePublishProperties());
    }

    private static String articleSnapshot() {
        var article = tools.jackson.databind.json.JsonMapper.shared().createObjectNode()
            .put("title", "已准备好的标题").put("cover_asset_id", "1");
        article.putArray("paragraphs").addObject().put("text", "正文").putObject("image")
            .put("asset_id", "1").put("caption", "资料图").put("rights_status", "LICENSED");
        return article.toString();
    }
}
