package org.dromara.heron.article.pipeline;

import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.app.controller.article.ArticleStudioController;
import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.article.pipeline.ArticleBundleService.Selection;
import org.dromara.heron.article.workbench.ArticleArtifactService;
import org.dromara.heron.article.workbench.ArticleProjectService;
import org.dromara.heron.article.workbench.ArticleVersionService;
import org.dromara.heron.article.workbench.ArticleVisualService;
import org.dromara.heron.domain.HeronArticleArtifact;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.dromara.heron.article.pipeline.ArticleBundleServiceTest.article;
import static org.dromara.heron.article.pipeline.ArticleBundleServiceTest.image;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 审核、冻结和预览必须使用同一张图、同一份凭据。所有图库调用由本地生成的 PNG 代替。 */
class ArticleImageHandoffRegressionTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ArticleImageSources sources = spy(new ArticleImageSources(null, "", "", "local-test"));
    private final ArticleArtifactService artifacts = mock(ArticleArtifactService.class);
    private final ArticleVisualService visuals = new ArticleVisualService(null, artifacts, null);

    @Test
    void absentImageCannotEnterTheSelectedSet() throws Exception {
        var first = image(12, 12, 48);
        var fallback = image(13, 13, 48);
        doReturn(null).when(sources).load("pexels", "12");
        doReturn(fallback).when(sources).load("pexels", "13");
        var candidates = List.of(first, fallback).stream().map(img -> new ArticleImageSources.Candidate(
            img.provider(), img.id(), img.title(), img.creator(), img.license(), img.sourcePage())).toList();
        var picked = new ArticleVisuals(sources).usablePick(candidates, 1, new HashSet<>(), new ArrayList<>(), 1);
        assertEquals("13", picked.selection().id());
        assertEquals(fallback.verificationSha256(), picked.selection().verificationSha256());
    }

    @Test
    void stageRoundTripReusesVerifiedFilesEvenWhenSecondDownloadWouldThrottle() throws Exception {
        var audited = new ArticleVisuals(sources);
        var picks = new LinkedHashMap<String, Selection>();
        var used = new HashSet<String>();
        var hashes = new ArrayList<Long>();
        for (int n = 1; n <= 4; n++) {
            var img = image(11 + n, 11 + n, 48);
            doReturn(img).doThrow(new HeronBusinessException(429, "article_image_upstream", "限流"))
                .when(sources).load(img.provider(), img.id());
            var candidate = new ArticleImageSources.Candidate(img.provider(), img.id(), img.title(),
                img.creator(), img.license(), img.sourcePage());
            var pick = audited.usablePick(List.of(candidate), 1, used, hashes, n);
            var stage = JSON.createObjectNode();
            pick.selection().writeTo(stage);
            assertEquals(64, stage.path("verificationSha256").asString("").length());
            picks.put(Integer.toString(n), Selection.fromStage(JSON.readTree(stage.toString())));
        }
        var draft = article().put("cover_rights_status", "LICENSED");
        var zip = new ArticleBundleService(sources).build(draft, picks);
        verify(sources, times(4)).load(eq("pexels"), anyString());

        var version = version(draft.toString());
        var render = render(version, zip);
        when(artifacts.latest(10L, "RENDER")).thenReturn(render);
        when(artifacts.read(40L)).thenReturn(zip);
        var preview = visuals.previewImages(version);
        assertEquals(4, preview.size());
        var first = preview.getFirst();
        assertEquals("1", first.assetId());
        assertEquals("data:image/png;base64," + Base64.getEncoder().encodeToString(image(12, 12, 48).bytes()), first.dataUrl());
        assertEquals("Author", first.attributionText());
        assertEquals("https://www.pexels.com/photo/solar-12/", first.sourcePageUrl());
        assertEquals("https://www.pexels.com/license/", first.licenseUrl());
        assertEquals("LICENSED", first.rightsStatus());
        assertFalse(first.aiGenerated());
        verify(artifacts).read(40L);

        zip[0] ^= 1;
        assertEquals("article_sandbox_package_invalid",
            assertThrows(HeronBusinessException.class, () -> visuals.previewImages(version)).getCode());
    }

    @Test
    void cacheMissRechecksAttributionAndBytesEvenForAnUnchangedLicenseClass() throws Exception {
        var original = image(12, 12, 48);
        var changedCredit = new ArticleImageSources.VerifiedImage(original.provider(), original.id(), original.title(),
            original.creator(), original.creatorUrl(), original.sourcePage(), original.imageUrl(), original.license(),
            original.licenseUrl(), original.evidence(), "Changed credit", original.mediaType(), original.bytes());
        doReturn(image(12, 12, 48), changedCredit, image(12, 14, 48)).when(sources).load("pexels", "12");
        String expected = original.verificationSha256();
        assertEquals(expected, sources.loadVerified("pexels", "12", expected).verificationSha256());
        for (int n = 0; n < 2; n++) {
            assertEquals("article_image_changed", assertThrows(HeronBusinessException.class,
                () -> sources.loadVerified("pexels", "12", expected)).getCode());
        }
        verify(sources, times(3)).load("pexels", "12");
    }

    @Test
    void legacySelectionsStillRecheckRightsAndHttpCannotSupplyProof() throws Exception {
        var input = JSON.createObjectNode().put("provider", "pexels").put("id", "12");
        var old = Selection.fromStage(input);
        assertNull(old.verificationSha256());
        input.put("verificationSha256", sources.retain(image(12, 12, 48)));
        assertEquals(old, JSON.readValue(input.toString(), Selection.class));
        var picks = Map.of("1", old, "2", new Selection("pexels", "13"),
            "3", new Selection("pexels", "14"), "4", new Selection("pexels", "15"));
        doReturn(image(12, 12, 48)).when(sources).load("pexels", "12");
        var draft = article().put("cover_rights_status", "PUBLIC_DOMAIN");
        var bundle = new ArticleBundleService(sources);
        assertEquals("article_image_rights",
            assertThrows(HeronBusinessException.class, () -> bundle.build(draft, picks)).getCode());
        draft.put("cover_rights_status", "LICENSED");
        ((ObjectNode) draft.path("paragraphs").get(0).path("image")).put("rights_status", "OWNED");
        assertEquals("article_image_rights",
            assertThrows(HeronBusinessException.class, () -> bundle.build(draft, picks)).getCode());
        verify(sources, times(2)).load("pexels", "12");
    }

    @Test
    void inaccessibleProjectAndMismatchedRenderNeverReadBytes() {
        var version = version(article().toString());
        var access = mock(HeronAccessService.class);
        var projects = mock(ArticleProjectService.class);
        var versions = mock(ArticleVersionService.class);
        when(access.requireActor()).thenReturn(77L);
        when(versions.get(10L)).thenReturn(version);
        when(projects.get(20L, 77L, false)).thenThrow(new HeronBusinessException(404, "article_project_not_found", "不可见"));
        var controller = new ArticleStudioController(versions, null, null, visuals, projects, access);
        assertEquals("article_project_not_found",
            assertThrows(HeronBusinessException.class, () -> controller.previewImages(10L)).getCode());
        verifyNoInteractions(artifacts);

        assertTrue(visuals.previewImages(version).isEmpty());
        var wrong = render(version, new byte[]{1});
        wrong.setTaskId(31L);
        when(artifacts.latest(10L, "RENDER")).thenReturn(wrong);
        assertEquals("article_bundle_identity",
            assertThrows(HeronBusinessException.class, () -> visuals.previewImages(version)).getCode());
        verify(artifacts, never()).read(anyLong());
    }

    private static HeronArticleVersion version(String content) {
        var version = new HeronArticleVersion();
        version.setId(10L);
        version.setProjectId(20L);
        version.setProductionTaskId(30L);
        version.setContentSnapshot(content);
        version.setContentSha256(DigestUtil.sha256Hex(content));
        return version;
    }

    private static HeronArticleArtifact render(HeronArticleVersion version, byte[] zip) {
        var render = new HeronArticleArtifact();
        render.setId(40L);
        render.setProjectId(version.getProjectId());
        render.setVersionId(version.getId());
        render.setTaskId(version.getProductionTaskId());
        render.setSha256(DigestUtil.sha256Hex(zip));
        render.setBytes((long) zip.length);
        return render;
    }
}
