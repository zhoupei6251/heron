package org.dromara.heron.api;

import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.app.controller.article.ArticleWorkController;
import org.dromara.heron.app.controller.ops.HeronExceptionHandler;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronArticleWork;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.bo.ArticleMarkdownBo;
import org.dromara.heron.domain.bo.ArticleReviewBo;
import org.dromara.heron.domain.bo.ArticleVersionBo;
import org.dromara.heron.domain.vo.ArticleVersionVo;
import org.dromara.heron.domain.vo.ArticleWorkVo;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.dromara.heron.persistence.mapper.HeronArticleWorkMapper;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
import org.dromara.heron.article.workbench.ArticleWorkServiceImpl;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ArticleWorkServiceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final HeronNewsCandidateMapper candidates = mock(HeronNewsCandidateMapper.class);
    private final HeronArticleWorkMapper works = mock(HeronArticleWorkMapper.class);
    private final HeronArticleVersionMapper versions = mock(HeronArticleVersionMapper.class);
    private final HeronAccessService access = mock(HeronAccessService.class);
    private final ArticleWorkServiceImpl service = new ArticleWorkServiceImpl(candidates, works, versions, access);
    private final Map<Long, HeronArticleVersion> rows = new HashMap<>();
    private final HeronNewsCandidate candidate = new HeronNewsCandidate();
    private HeronArticleWork work;

    @BeforeEach
    void setUp() {
        when(access.requireActor()).thenReturn(7L);
        when(access.isSelfOrAdmin(7L)).thenReturn(true);
        candidate.setTitle("热点选题");
        candidate.setEvidence("{\"items\":[{\"sourceUrl\":\"https://example.test/news/1\"}]}");
        candidate.setActiveTaskId(42L);
        when(candidates.selectById(10L)).thenReturn(candidate);
        when(works.findByCandidateId(10L)).thenAnswer(call -> work);
        when(works.insert(any(HeronArticleWork.class))).thenAnswer(call -> {
            work = call.getArgument(0);
            return 1;
        });
        when(works.selectById(any(Long.class))).thenAnswer(call -> work);
        when(works.lockById(anyLong())).thenAnswer(call -> work);
        when(works.selectVoById(any(Long.class))).thenAnswer(call -> {
            var vo = new ArticleWorkVo();
            BeanUtils.copyProperties(work, vo);
            return vo;
        });
        when(works.updateById(any(HeronArticleWork.class))).thenAnswer(call -> {
            HeronArticleWork update = call.getArgument(0);
            work.setLatestVersionId(update.getLatestVersionId());
            return 1;
        });
        when(versions.insert(any(HeronArticleVersion.class))).thenAnswer(call -> {
            HeronArticleVersion row = call.getArgument(0);
            rows.put(row.getId(), row);
            return 1;
        });
        when(versions.selectById(any(Long.class))).thenAnswer(call -> rows.get(call.getArgument(0)));
        when(versions.selectVoById(any(Long.class))).thenAnswer(call -> {
            var vo = new ArticleVersionVo();
            BeanUtils.copyProperties(rows.get(call.getArgument(0)), vo);
            return vo;
        });
        when(versions.updateById(any(HeronArticleVersion.class))).thenAnswer(call -> {
            HeronArticleVersion update = call.getArgument(0);
            HeronArticleVersion row = rows.get(update.getId());
            row.setReviewStatus(update.getReviewStatus());
            row.setReviewSha256(update.getReviewSha256());
            row.setReviewBy(update.getReviewBy());
            row.setReviewAt(update.getReviewAt());
            row.setReviewReason(update.getReviewReason());
            return 1;
        });
    }

    @Test
    void sameCandidateReusesWorkAndKeepsEvidenceFromFirstCreate() {
        ArticleWorkVo first = service.create(10L);
        candidate.setEvidence("{\"items\":[]}");
        ArticleWorkVo replay = service.create(10L);
        assertEquals(first.getId(), replay.getId());
        assertTrue(replay.getEvidenceSnapshot().contains("example.test"));
        verify(works, times(1)).insert(any(HeronArticleWork.class));
        verify(candidates, times(1)).selectById(10L);
        verifyNoMoreInteractions(candidates);
    }

    @Test
    void duplicateInsertReturnsTheCommittedWorkForTheSameOwner() {
        when(works.insert(any(HeronArticleWork.class))).thenAnswer(call -> {
            work = call.getArgument(0);
            throw new DuplicateKeyException("candidate already exists");
        });
        assertEquals(7L, service.create(10L).getOwnerId());
    }

    @Test
    void doesNotExposeAnotherOwnersWorkOnCreateOrRead() {
        long workId = service.create(10L).getId();
        when(access.requireActor()).thenReturn(8L);
        when(access.isSelfOrAdmin(7L)).thenReturn(false);
        assertThrows(HeronAccessException.class, () -> service.create(10L));
        assertThrows(HeronAccessException.class, () -> service.get(workId));
    }

    @Test
    void rejectsSyntheticVideoCandidate() {
        candidate.setSourceKind(HeronNewsCandidate.SOURCE_DATA_BOARD);
        assertCode("article_candidate_ineligible", () -> service.create(10L));
        verifyNoInteractions(versions);
    }

    @Test
    void editsSaveNewVersionsAndProtectAgainstStaleEditors() {
        long workId = service.create(10L).getId();
        ObjectNode draft = article();
        var first = service.saveVersion(workId, new ArticleVersionBo(null, draft));
        draft.put("title", "修改后的标题");
        assertCode("article_version_conflict", () -> service.saveVersion(workId, new ArticleVersionBo(null, draft)));
        var second = service.saveVersion(workId, new ArticleVersionBo(first.getId(), draft));
        assertEquals(2, second.getVersionNo());
        assertNotEquals(first.getContentSha256(), second.getContentSha256());
        assertNotEquals(first.getId(), second.getId());
        assertFalse(rows.get(first.getId()).getContentSnapshot().contains("修改后的标题"));
        assertEquals(second.getId(), service.get(workId).getLatestVersionId());
    }

    @Test
    void incompleteDraftCanBeStoredButCannotBeSandboxApproved() {
        long workId = service.create(10L).getId();
        var draft = service.saveVersion(workId, new ArticleVersionBo(null, JSON.createObjectNode().put("title", "草稿")));
        var error = assertThrows(HeronBusinessException.class, () -> service.review(workId, draft.getId(),
            new ArticleReviewBo(draft.getContentSha256(), "approved", null)));
        assertEquals("article_contract_invalid", error.getCode());
        assertTrue(error.getMessage().contains("paragraphs"));
        verify(versions, never()).updateById(any(HeronArticleVersion.class));
    }

    @Test
    void sandboxApprovalIsBoundToCurrentExactSnapshotAndDoesNotCarryForward() {
        long workId = service.create(10L).getId();
        var first = service.saveVersion(workId, new ArticleVersionBo(null, article()));
        assertEquals(DigestUtil.sha256Hex(first.getContentSnapshot()), first.getContentSha256());
        assertCode("article_review_hash", () -> service.review(workId, first.getId(), new ArticleReviewBo("a".repeat(64), "approved", null)));
        var approve = new ArticleReviewBo(first.getContentSha256(), "approved", null);
        var approved = service.review(workId, first.getId(), approve);
        assertEquals("sandbox_approved", approved.getReviewStatus());
        assertEquals(first.getContentSha256(), approved.getReviewSha256());
        assertEquals(7L, approved.getReviewBy());
        assertEquals("sandbox_approved", service.review(workId, first.getId(), approve).getReviewStatus());
        verify(versions, times(1)).updateById(any(HeronArticleVersion.class));
        var next = service.saveVersion(workId, new ArticleVersionBo(first.getId(), article()));
        assertEquals("pending", next.getReviewStatus());
        assertNull(next.getReviewSha256());
        assertCode("article_version_conflict", () -> service.review(workId, first.getId(), approve));
    }

    @Test
    void rejectionRequiresReasonAndCannotBeOverwritten() {
        long id = service.create(10L).getId();
        var version = service.saveVersion(id, new ArticleVersionBo(null, article()));
        String sha = version.getContentSha256();
        assertCode("article_review_invalid", () -> service.review(id, version.getId(), new ArticleReviewBo(sha, "rejected", " ")));
        assertEquals("sandbox_rejected", service.review(id, version.getId(), new ArticleReviewBo(sha, "rejected", "出处待核")).getReviewStatus());
        assertCode("article_review_conflict", () -> service.review(id, version.getId(), new ArticleReviewBo(sha, "approved", null)));
    }

    @Test
    void aVersionFromAnotherWorkIsNeverReturnedById() {
        long id = service.create(10L).getId();
        var version = service.saveVersion(id, new ArticleVersionBo(null, article()));
        rows.get(version.getId()).setWorkId(id + 1);
        assertThrows(HeronAccessException.class, () -> service.version(id, version.getId()));
    }

    @Test
    void reviewDetectsStoredSnapshotTamperingEvenIfSuppliedFingerprintMatches() {
        long id = service.create(10L).getId();
        var version = service.saveVersion(id, new ArticleVersionBo(null, article()));
        rows.get(version.getId()).setContentSnapshot("{}");
        assertCode("article_review_hash", () -> service.review(id, version.getId(),
            new ArticleReviewBo(version.getContentSha256(), "approved", null)));
    }

    @Test
    void sandboxReviewIsRoutedOverHttpAndHasNoPublishEndpoint() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new ArticleWorkController(service))
            .setControllerAdvice(new HeronExceptionHandler()).build();
        long id = service.create(10L).getId();
        var version = service.saveVersion(id, new ArticleVersionBo(null, article()));
        String route = "/heron/articleWork/" + id + "/versions/" + version.getId();
        String data = "{\"contentSha256\":\"" + version.getContentSha256() + "\",\"decision\":\"approved\"}";
        mvc.perform(post(route + "/sandbox-review").contentType("application/json").content(data))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.reviewStatus").value("sandbox_approved"));
        mvc.perform(post(route + "/publish").contentType("application/json").content(data))
            .andExpect(status().isNotFound());
        verify(access).requirePermission("heron:articleWork:review");
    }

    @Test
    void rejectsOversizedDraftBeforeWritingVersion() {
        long id = service.create(10L).getId();
        var large = JSON.createObjectNode().put("text", "文".repeat(22000));
        assertCode("article_draft_too_large", () -> service.saveVersion(id, new ArticleVersionBo(null, large)));
        verifyNoInteractions(versions);
    }

    @Test
    void importsEditedMarkdownAsNewVersionAndKeepsPreviousCover() {
        long workId = service.create(10L).getId();
        var first = service.saveVersion(workId, new ArticleVersionBo(null, article()));
        String markdown = "# 改过的标题\n\n第一段。\n\n![资料图：说明](images/2.jpg)\n\n"
            + "资料图：说明 · 摄影师 · [来源 Pexels](<https://pexels.test/p>) · [Pexels License](<https://pexels.test/l>)\n\n第二段。\n";
        var imported = service.importMarkdown(workId, new ArticleMarkdownBo(first.getId(), null, markdown));
        assertEquals(2, imported.getVersionNo());
        assertEquals("pending", imported.getReviewStatus());
        JsonNode content = JSON.readTree(imported.getContentSnapshot());
        assertEquals("改过的标题", content.path("title").asString());
        assertEquals("1", content.path("cover_asset_id").asString());
        assertEquals(2, content.path("paragraphs").size());
        assertEquals("2", content.path("paragraphs").get(0).path("image").path("asset_id").asString());
    }

    @Test
    void markdownImportRejectsBadCoverIdMissingHeadingAndStaleVersion() {
        long workId = service.create(10L).getId();
        var first = service.saveVersion(workId, new ArticleVersionBo(null, article()));
        assertCode("article_markdown_invalid", () -> service.importMarkdown(workId,
            new ArticleMarkdownBo(first.getId(), "not-an-id", "# 标题\n\n正文。")));
        assertCode("article_markdown_invalid", () -> service.importMarkdown(workId,
            new ArticleMarkdownBo(first.getId(), null, "没有标题")));
        assertCode("article_version_conflict", () -> service.importMarkdown(workId,
            new ArticleMarkdownBo(null, null, "# 标题\n\n正文。")));
    }

    private static ObjectNode article() {
        ObjectNode article = JSON.createObjectNode().put("title", "热点解析").put("cover_asset_id", "1");
        var paragraphs = article.putArray("paragraphs");
        // 正文 4 段、4 张配图：发布契约要求 4-8 张，正文 2200-3000 字。
        for (int i = 1; i <= 4; i++) {
            paragraphs.addObject().put("text", "文".repeat(600)).putObject("image")
                .put("asset_id", Integer.toString(i)).put("caption", "资料图");
        }
        return article;
    }

    private static void assertCode(String expected, Runnable action) {
        assertEquals(expected, assertThrows(HeronBusinessException.class, action::run).getCode());
    }
}
