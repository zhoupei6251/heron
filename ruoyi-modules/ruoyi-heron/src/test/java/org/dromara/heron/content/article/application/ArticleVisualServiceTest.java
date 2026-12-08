package org.dromara.heron.content.article.application;

import org.dromara.heron.config.properties.ArticleVisualProperties;
import org.dromara.heron.content.article.v2.ArticleDocument;
import org.dromara.heron.content.article.v2.ArticlePlan;
import org.dromara.heron.domain.HeronArticleVisual;
import org.dromara.heron.domain.HeronArticleArtifact;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronArticleVisualMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 视觉硬门：权利未知不换图，数据卡不能脱离事实 Claim。 */
class ArticleVisualServiceTest {

    @Test
    void replaceRejectsUnknownRights() {
        var visuals = mock(HeronArticleVisualMapper.class);
        var service = service(visuals, mock(ArticleArtifactService.class), mock(ArticleVisualProperties.class));
        var visual = new HeronArticleVisual();
        visual.setId(1L);
        visual.setVersionId(10L);
        visual.setSlotId("cover");
        visual.setSpecJson("{}");
        when(visuals.selectOne(any())).thenReturn(visual);

        var error = assertThrows(HeronBusinessException.class,
            () -> service.replace(10L, "cover", "123", "说明", "UNKNOWN", 7L));

        assertEquals("article_visual_rights_unknown", error.getCode());
        verify(visuals, never()).updateById(any(HeronArticleVisual.class));
    }

    @Test
    void planRejectsDataCardWithoutClaim() {
        var visuals = mock(HeronArticleVisualMapper.class);
        var artifacts = mock(ArticleArtifactService.class);
        var policy = mock(ArticleVisualProperties.class);
        when(policy.getTemplateVersion()).thenReturn("visual-v1");
        when(policy.getCoverWidth()).thenReturn(1200);
        when(policy.getCoverHeight()).thenReturn(675);
        when(policy.getInlineWidth()).thenReturn(800);
        when(policy.getInlineHeight()).thenReturn(450);
        var artifact = new HeronArticleArtifact();
        artifact.setId(99L);
        when(artifacts.storeText(anyLong(), any(), any(), anyLong(), anyString(), anyString(), anyString(), anyLong()))
            .thenReturn(artifact);
        var service = service(visuals, artifacts, policy);
        var visual = new ArticleDocument.ArticleVisual("vis1", "p1", "INLINE", "DATA_CARD",
            "asset-1", "说明", "LICENSED", "NONE");
        var block = new ArticleDocument.ArticleBlock("p1", "PARAGRAPH", "正文", List.of(), "vis1");
        var document = new ArticleDocument(ArticleDocument.SCHEMA, "标题", List.of(block), List.of(visual), List.of());

        var error = assertThrows(HeronBusinessException.class,
            () -> service.plan(1L, 2L, document, ArticlePlan.fromLegacy(null), null, 7L));

        assertEquals("article_visual_claim_missing", error.getCode());
        assertTrue(error.getMessage().contains("p1"));
    }

    @Test
    void legacyDocumentCarriesAssetRightsIntoVisualFacts() {
        var article = tools.jackson.databind.json.JsonMapper.builder().build().createObjectNode()
            .put("title", "标题").put("cover_asset_id", "1").put("cover_rights_status", "LICENSED");
        article.putArray("paragraphs").addObject().put("text", "正文")
            .putObject("image").put("asset_id", "1").put("caption", "资料图").put("rights_status", "PUBLIC_DOMAIN");

        var document = ArticleDocument.fromLegacy(article);

        assertEquals("LICENSED", document.cover().rightsStatus());
        assertEquals("PUBLIC_DOMAIN", document.visuals().getFirst().rightsStatus());
    }

    private ArticleVisualService service(HeronArticleVisualMapper visuals, ArticleArtifactService artifacts,
                                         ArticleVisualProperties policy) {
        return new ArticleVisualService(visuals, artifacts, policy);
    }
}
