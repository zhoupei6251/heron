package org.dromara.heron.article.pipeline;

import org.dromara.heron.article.publish.ArticleSandboxPublisherTest;
import org.dromara.heron.article.publish.ArticleSandboxPublisher;
import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.config.properties.ArticleSandboxProperties;
import org.dromara.heron.article.workbench.ArticleArtifactService;
import org.dromara.heron.domain.HeronArticleArtifact;
import org.dromara.heron.domain.HeronArticleSandboxAttempt;
import org.dromara.heron.domain.HeronArticleSandboxBundle;
import org.dromara.heron.domain.HeronArticleWork;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.bo.ArticleSandboxSubmitBo;
import org.dromara.heron.domain.vo.ArticleSandboxAttemptVo;
import org.dromara.heron.domain.vo.ArticleVersionVo;
import org.dromara.heron.persistence.mapper.HeronArticleSandboxAttemptMapper;
import org.dromara.heron.persistence.mapper.HeronArticleSandboxBundleMapper;
import org.dromara.heron.persistence.mapper.HeronArticleWorkMapper;
import org.dromara.heron.api.IArticleWorkService;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ArticleSandboxServiceTest {
    private static final byte[] ZIP = "frozen bytes".getBytes(StandardCharsets.UTF_8);
    private static final String SHA = DigestUtil.sha256Hex(ZIP);
    private static final String SNAPSHOT = "{\"title\":\"稿件\"}";
    private static final String CONTENT_SHA = DigestUtil.sha256Hex(SNAPSHOT);
    private static final ArticleSandboxSubmitBo INPUT = new ArticleSandboxSubmitBo(5L, SHA, "sandbox-one", 3L, "2026-12-03-am");
    private final IArticleWorkService articles = mock(IArticleWorkService.class);
    private final HeronArticleWorkMapper works = mock(HeronArticleWorkMapper.class);
    private final HeronArticleSandboxBundleMapper bundles = mock(HeronArticleSandboxBundleMapper.class);
    private final HeronArticleSandboxAttemptMapper attempts = mock(HeronArticleSandboxAttemptMapper.class);
    private final HeronAccessService access = mock(HeronAccessService.class);
    private final ArticleSandboxPublisher publisher = mock(ArticleSandboxPublisher.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final ArticleSandboxProperties policy = new ArticleSandboxProperties();
    private final ArticleBundleService assembler = mock(ArticleBundleService.class);
    private final ArticleEvidenceStorage evidence = mock(ArticleEvidenceStorage.class);
    private final ArticleArtifactService artifacts = mock(ArticleArtifactService.class);
    private final ArticleSandboxService service = new ArticleSandboxService(articles, works, bundles, attempts,
        access, policy, assembler, publisher, evidence, artifacts, transactions);
    private final ArticleVersionVo version = new ArticleVersionVo();
    private final HeronArticleWork work = new HeronArticleWork();
    private final HeronArticleSandboxBundle bundle = new HeronArticleSandboxBundle();
    private HeronArticleSandboxAttempt row;

    @BeforeEach
    void setup() {
        policy.setEnabled(true);
        policy.setAccounts(Map.of("sandbox-one", Set.of(3L)));
        when(access.requireActor()).thenReturn(9L);
        when(articles.version(1L, 2L)).thenReturn(version);
        version.setId(2L);
        version.setWorkId(1L);
        version.setContentSnapshot(SNAPSHOT);
        version.setContentSha256(CONTENT_SHA);
        version.setReviewStatus("sandbox_approved");
        version.setReviewSha256(CONTENT_SHA);
        work.setId(1L);
        work.setLatestVersionId(2L);
        work.setEvidenceSnapshot("{\"items\":[{\"sourceId\":3}]}");
        when(works.lockById(1L)).thenReturn(work);
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        bundle.setId(5L);
        bundle.setWorkId(1L);
        bundle.setVersionId(2L);
        bundle.setBundleSha256(SHA);
        bundle.setContentSha256(CONTENT_SHA);
        bundle.setArchive(ZIP);
        when(bundles.selectById(5L)).thenReturn(bundle);
        when(attempts.findSlot(INPUT.account(), INPUT.slotKey())).thenAnswer(call -> row);
        when(attempts.insert(any(HeronArticleSandboxAttempt.class))).thenAnswer(call -> {
            row = call.getArgument(0);
            return 1;
        });
        when(attempts.selectById(anyLong())).thenAnswer(call -> row);
        when(attempts.selectVoById(anyLong())).thenAnswer(call -> {
            var vo = new ArticleSandboxAttemptVo();
            BeanUtils.copyProperties(row, vo);
            return vo;
        });
        when(attempts.update(any(HeronArticleSandboxAttempt.class), any())).thenAnswer(call -> {
            HeronArticleSandboxAttempt update = call.getArgument(0);
            row.setStatus(update.getStatus());
            row.setReceiptJson(update.getReceiptJson());
            row.setFailureCode(update.getFailureCode());
            return 1;
        });
        when(publisher.run(any(), any())).thenAnswer(call -> ArticleSandboxPublisher.receipt(call.getArgument(0)));
    }

    @Test
    void freezePersistsExactBytesAndDownloadDoesNotReassemble() {
        when(assembler.build(any(), eq(Map.of()))).thenReturn(ZIP);
        when(bundles.insert(any(HeronArticleSandboxBundle.class))).thenAnswer(call -> {
            HeronArticleSandboxBundle saved = call.getArgument(0);
            when(bundles.selectById(saved.getId())).thenReturn(saved);
            return 1;
        });
        var frozen = service.freeze(1, 2, Map.of());
        assertEquals(SHA, frozen.bundleSha256());
        assertArrayEquals(ZIP, service.download(1, 2, frozen.id()));
        verify(assembler, times(1)).build(any(), eq(Map.of()));
    }

    @Test
    void runBundleRegistrationAndReceiptKeepTheOriginalZip() throws Exception {
        byte[] archive = ArticleSandboxPublisherTest.fixture(true, true, CONTENT_SHA);
        var render = runBundle(archive);
        when(bundles.insert(any(HeronArticleSandboxBundle.class))).thenAnswer(call -> {
            HeronArticleSandboxBundle saved = call.getArgument(0);
            when(bundles.selectById(saved.getId())).thenReturn(saved);
            when(bundles.findDigest(2L, render.getSha256())).thenReturn(saved);
            return 1;
        });
        doAnswer(call -> new ArticleSandboxPublisher().run(call.getArgument(0), call.getArgument(1)))
            .when(publisher).run(any(), any());

        var registered = service.freezeFromRun(1, 2);
        assertEquals(render.getSha256(), registered.bundleSha256());
        assertEquals(registered.id(), service.freezeFromRun(1, 2).id());
        assertArrayEquals(archive, service.download(1, 2, registered.id()));
        var receipt = service.submit(1, 2, new ArticleSandboxSubmitBo(registered.id(), render.getSha256(),
            INPUT.account(), INPUT.sourceId(), INPUT.slotKey()));
        assertEquals("sandbox_completed", receipt.getStatus());
        var json = JsonMapper.shared().readTree(receipt.getReceiptJson());
        assertEquals(render.getSha256(), json.path("bundleSha256").asString());
        assertFalse(json.path("platformPublished").asBoolean(true));
        verify(bundles, times(1)).insert(any(HeronArticleSandboxBundle.class));
        verifyNoInteractions(assembler);
    }

    @Test
    void runVersionCannotUseReassembledBundleOrMismatchedArchive() throws Exception {
        byte[] archive = ArticleSandboxPublisherTest.fixture(true, true, CONTENT_SHA);
        runBundle(archive);
        assertEquals("article_sandbox_run_bundle_required", assertThrows(HeronBusinessException.class,
            () -> service.freeze(1, 2, Map.of())).getCode());
        rejects("article_sandbox_run_bundle_required"); // 旧登记的包不是该 Run 的字节。
        when(artifacts.read(77L)).thenReturn(ZIP);
        assertEquals("article_sandbox_package_invalid", assertThrows(HeronBusinessException.class,
            () -> service.freezeFromRun(1, 2)).getCode());
        verify(bundles, never()).insert(any(HeronArticleSandboxBundle.class));
        verify(attempts, never()).insert(any(HeronArticleSandboxAttempt.class));
        verifyNoInteractions(assembler, publisher);
    }

    private HeronArticleArtifact runBundle(byte[] archive) {
        version.setProductionTaskId(66L);
        var render = new HeronArticleArtifact();
        render.setId(77L);
        render.setSha256(DigestUtil.sha256Hex(archive));
        when(artifacts.requireRunBundle(2L, 66L)).thenReturn(render);
        when(artifacts.read(77L)).thenReturn(archive);
        return render;
    }

    @Test
    void freezeRegistersBundleInObjectStorageAndDownloadFallsBackToIt() {
        when(assembler.build(any(), eq(Map.of()))).thenReturn(ZIP);
        when(bundles.insert(any(HeronArticleSandboxBundle.class))).thenAnswer(call -> {
            HeronArticleSandboxBundle saved = call.getArgument(0);
            when(bundles.selectById(saved.getId())).thenReturn(saved);
            return 1;
        });
        when(evidence.store(1L, 2L, CONTENT_SHA, SHA, ZIP))
            .thenReturn(new ArticleEvidenceStorage.Stored("qiniu", "heron/article/1/2/" + SHA + ".zip"));
        service.freeze(1, 2, Map.of());
        verify(evidence).store(1L, 2L, CONTENT_SHA, SHA, ZIP);
        verify(bundles).updateById(argThat((HeronArticleSandboxBundle row) -> ("heron/article/1/2/" + SHA + ".zip").equals(row.getOssKey())));

        // 库内副本被清理后，同一份指纹仍能从对象存储取回。
        bundle.setArchive(null);
        bundle.setOssKey("heron/article/1/2/" + SHA + ".zip");
        bundle.setOssConfig("qiniu");
        when(evidence.fetch("qiniu", "heron/article/1/2/" + SHA + ".zip")).thenReturn(ZIP);
        assertArrayEquals(ZIP, service.download(1, 2, 5L));
    }

    @Test
    void startsInCommittedTransactionAndSameSlotNeverRunsTwice() {
        var first = service.submit(1, 2, INPUT);
        var ordered = inOrder(attempts, transactions, publisher);
        ordered.verify(attempts).insert(any(HeronArticleSandboxAttempt.class));
        ordered.verify(transactions).commit(any());
        ordered.verify(publisher).run(any(), any());
        var replay = service.submit(1, 2, INPUT);
        assertEquals(first.getId(), replay.getId());
        assertEquals("sandbox_completed", replay.getStatus());
        assertFalse(JsonMapper.shared().readTree(replay.getReceiptJson()).path("platformPublished").asBoolean(true));
        verify(publisher, times(1)).run(any(), any());
    }

    @Test
    void refusesAccountAndSourceUnlessBothAreExplicitlyAdmitted() {
        policy.setEnabled(false);
        rejects("article_sandbox_disabled");
        policy.setEnabled(true);
        policy.setAccounts(Map.of("another", Set.of(3L)));
        rejects("article_sandbox_gray_denied");
        policy.setAccounts(Map.of("sandbox-one", Set.of(99L)));
        rejects("article_sandbox_gray_denied");
        policy.setAccounts(Map.of("sandbox-one", Set.of(3L)));
        work.setEvidenceSnapshot("{\"items\":[{\"sourceId\":99}]}");
        rejects("article_sandbox_gray_denied");
        verify(attempts, never()).insert(any(HeronArticleSandboxAttempt.class));
        verifyNoInteractions(publisher);
    }

    @Test
    void changesToCurrentVersionOrBundleBytesCannotStartAnAttempt() {
        work.setLatestVersionId(7L);
        rejects("article_sandbox_stale");
        work.setLatestVersionId(2L);
        bundle.setArchive(new byte[] {1});
        rejects("article_sandbox_bundle_hash");
        verify(attempts, never()).insert(any(HeronArticleSandboxAttempt.class));
    }

    @Test
    void lostResultKeepsUnknownAndDoesNotRetryEvenIfCalledAgain() {
        doThrow(new IllegalStateException("simulated worker result lost")).when(publisher).run(any(), any());
        assertEquals("unknown", service.submit(1, 2, INPUT).getStatus());
        assertEquals("unknown", service.submit(1, 2, INPUT).getStatus());
        verify(publisher, times(1)).run(any(), any());
    }

    @Test
    void anotherInFlightAttemptCannotStartTheSameAccountOrWork() {
        when(attempts.insert(any(HeronArticleSandboxAttempt.class))).thenThrow(new DuplicateKeyException("busy"));
        rejects("article_sandbox_busy");
        verifyNoInteractions(publisher);
    }

    @Test
    void reportsOnlyLocalReceiptWithExactInputs() {
        var response = service.submit(1, 2, INPUT);
        var receipt = JsonMapper.shared().readTree(response.getReceiptJson());
        assertEquals("sandbox", receipt.path("publishSource").asString());
        assertEquals(INPUT.account(), receipt.path("account").asString());
        assertEquals(SHA, receipt.path("bundleSha256").asString());
        assertFalse(receipt.hasNonNull("workUrl"));
    }

    @Test
    void anUnsettledAttemptCannotBeReleasedWhileWorkerMayStillBeRunning() {
        doThrow(new IllegalStateException("simulated")).when(publisher).run(any(), any());
        var response = service.submit(1, 2, INPUT);
        assertThrows(HeronBusinessException.class, () -> service.resolve(1, 2, response.getId(), SHA, true, "已停止"));
        row.setCreateTime(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(3));
        assertEquals("not_submitted", service.resolve(1, 2, response.getId(), SHA, true, "核对无提交").getStatus());
        verify(publisher, times(1)).run(any(), any());
    }

    private void rejects(String code) {
        assertEquals(code, assertThrows(HeronBusinessException.class, () -> service.submit(1, 2, INPUT)).getCode());
    }
}
