package org.dromara.heron.content.publish.toutiao;

import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.config.properties.ArticlePublishProperties;
import org.dromara.heron.content.article.application.ArticleArtifactService;
import org.dromara.heron.content.article.application.ArticlePublishAdmissionService;
import org.dromara.heron.content.article.v2.ArticleDocument;
import org.dromara.heron.domain.HeronArticleArtifact;
import org.dromara.heron.domain.HeronArticlePublishAttempt;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticlePublicationMapper;
import org.dromara.heron.persistence.mapper.HeronArticlePublishAttemptMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ArticlePublishServiceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void submitRejectsContentChangedAfterPrepareBeforeCallingTransport() {
        HeronArticlePublishAttemptMapper attempts = mock(HeronArticlePublishAttemptMapper.class);
        HeronArticleVersionMapper versions = mock(HeronArticleVersionMapper.class);
        ArticlePublishTransport transport = mock(ArticlePublishTransport.class);
        ArticleArtifactService artifacts = mock(ArticleArtifactService.class);

        HeronArticlePublishAttempt attempt = new HeronArticlePublishAttempt();
        attempt.setId(1L);
        attempt.setProjectId(2L);
        attempt.setVersionId(3L);
        attempt.setAccountAlias("fixture");
        attempt.setStatus("PREPARED");
        attempt.setPayloadHash("prepared-payload-hash");
        attempt.setTitle("准备时的标题");
        when(attempts.selectById(1L)).thenReturn(attempt);
        when(attempts.update(any(), any())).thenReturn(1);

        var article = JSON.createObjectNode().put("title", "提交前已经改稿").put("cover_asset_id", "cover");
        article.putArray("paragraphs").addObject().put("text", "新的正文");
        String snapshot = article.toString();
        HeronArticleVersion version = new HeronArticleVersion();
        version.setId(3L);
        version.setProjectId(2L);
        version.setContentSnapshot(snapshot);
        version.setContentSha256(DigestUtil.sha256Hex(snapshot));
        when(versions.selectById(3L)).thenReturn(version);
        when(transport.submit(anyLong(), any(), any(), any(), any(), anyBoolean()))
            .thenReturn(new ArticlePublishTransport.Result("failed", null, "test", "{}"));
        when(artifacts.storeText(anyLong(), any(), any(), anyLong(), any(), any(), any(), anyLong()))
            .thenReturn(new HeronArticleArtifact());

        ArticlePublishService service = new ArticlePublishService(attempts,
            mock(HeronArticlePublicationMapper.class), versions, mock(HeronArticleProjectMapper.class),
            mock(ArticlePublishAdmissionService.class), artifacts, transport, new ArticlePublishProperties());

        assertThrows(HeronBusinessException.class, () -> service.submit(1L, 9L));
        verify(transport, never()).submit(anyLong(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void transportTimeoutBecomesUnknownAndNeverAutoResubmits() {
        HeronArticlePublishAttemptMapper attempts = mock(HeronArticlePublishAttemptMapper.class);
        HeronArticleVersionMapper versions = mock(HeronArticleVersionMapper.class);
        ArticlePublishTransport transport = mock(ArticlePublishTransport.class);
        ArticleArtifactService artifacts = mock(ArticleArtifactService.class);

        String snapshot = articleSnapshot();
        ArticleDocument document = ArticleDocument.fromLegacy(JSON.readTree(snapshot));
        String payloadHash = DigestUtil.sha256Hex((document.canonicalJson() + "\nmanual-account\n"
            + document.title()).getBytes(StandardCharsets.UTF_8));
        HeronArticlePublishAttempt prepared = new HeronArticlePublishAttempt();
        prepared.setId(1L);
        prepared.setProjectId(2L);
        prepared.setVersionId(3L);
        prepared.setAccountAlias("manual-account");
        prepared.setStatus("PREPARED");
        prepared.setPayloadHash(payloadHash);
        prepared.setTitle(document.title());
        HeronArticlePublishAttempt unknown = new HeronArticlePublishAttempt();
        unknown.setId(1L);
        unknown.setStatus("UNKNOWN");
        when(attempts.selectById(1L)).thenReturn(prepared, unknown);
        when(attempts.update(any(), any())).thenReturn(1);

        HeronArticleVersion version = new HeronArticleVersion();
        version.setId(3L);
        version.setProjectId(2L);
        version.setContentSnapshot(snapshot);
        version.setContentSha256(DigestUtil.sha256Hex(snapshot));
        when(versions.selectById(3L)).thenReturn(version);
        when(transport.submit(anyLong(), any(), any(), any(), any(), anyBoolean()))
            .thenThrow(new HeronBusinessException(503, "toutiao_worker_timeout", "回执超时"));

        ArticlePublishService service = new ArticlePublishService(attempts,
            mock(HeronArticlePublicationMapper.class), versions, mock(HeronArticleProjectMapper.class),
            mock(ArticlePublishAdmissionService.class), artifacts, transport, new ArticlePublishProperties());

        var result = service.submit(1L, 9L);

        assertEquals("UNKNOWN", result.getStatus());
        verify(transport, org.mockito.Mockito.times(1))
            .submit(anyLong(), any(), any(), any(), any(), anyBoolean());
    }

    private static String articleSnapshot() {
        var article = JSON.createObjectNode().put("title", "已准备好的标题").put("cover_asset_id", "1");
        article.putArray("paragraphs").addObject().put("text", "正文").putObject("image")
            .put("asset_id", "1").put("caption", "资料图").put("rights_status", "LICENSED");
        return article.toString();
    }
}
