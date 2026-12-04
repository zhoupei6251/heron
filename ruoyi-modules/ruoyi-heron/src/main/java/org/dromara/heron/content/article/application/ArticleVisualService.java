package org.dromara.heron.content.article.application;

import cn.hutool.core.util.IdUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.ArticleVisualProperties;
import org.dromara.heron.content.article.v2.ArticleDocument;
import org.dromara.heron.content.article.v2.ArticlePlan;
import org.dromara.heron.content.article.v2.VisualSpec;
import org.dromara.heron.domain.HeronArticleVisual;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronArticleVisualMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 封面与正文视觉分离：先决定为什么需要，再决定素材与渲染。 */
@Service
@RequiredArgsConstructor
public class ArticleVisualService {

    private final HeronArticleVisualMapper visuals;
    private final ArticleArtifactService artifacts;
    private final ArticleVisualProperties policy;

    @Transactional(rollbackFor = Exception.class)
    public List<HeronArticleVisual> plan(long projectId, long versionId, ArticleDocument document,
                                         ArticlePlan plan, long actor) {
        if (document == null) throw new HeronBusinessException(400, "article_visual_document", "缺少 ArticleDocument");
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        visuals.delete(QueryBuilder.lambda(HeronArticleVisual.class)
            .eq(HeronArticleVisual::getVersionId, versionId).build());
        Map<String, ArticleDocument.ArticleVisual> bySlot = new LinkedHashMap<>();
        document.visuals().forEach(visual -> bySlot.put(visual.slotId(), visual));
        List<HeronArticleVisual> result = new ArrayList<>();
        ArticleDocument.ArticleVisual cover = document.cover();
        if (cover == null) {
            result.add(insert(projectId, versionId, "cover", "COVER", "TYPOGRAPHIC_COVER",
                null, "", "NOT_REQUIRED_ORIGINAL", "NONE", null, plan, actor, now));
        } else {
            result.add(insert(projectId, versionId, cover.slotId(), "COVER", cover.decision(),
                cover.assetId(), cover.caption(), cover.rightsStatus(), cover.aigcStatus(), cover, plan, actor, now));
        }
        for (ArticleDocument.ArticleBlock block : document.bodyBlocks()) {
            ArticleDocument.ArticleVisual visual = block.visualId() == null ? null : bySlot.get(block.blockId());
            if (visual == null && block.visualId() != null) {
                visual = document.visuals().stream().filter(v -> block.visualId().equals(v.visualId())).findFirst().orElse(null);
            }
            if (visual == null) {
                result.add(insert(projectId, versionId, block.blockId(), "INLINE", "NONE",
                    null, "", "NOT_REQUIRED_ORIGINAL", "NONE", null, plan, actor, now));
            } else {
                result.add(insert(projectId, versionId, block.blockId(), "INLINE", visual.decision(),
                    visual.assetId(), visual.caption(), visual.rightsStatus(), visual.aigcStatus(), visual, plan, actor, now));
            }
        }
        return result;
    }

    public List<HeronArticleVisual> list(long versionId) {
        return visuals.selectList(QueryBuilder.lambda(HeronArticleVisual.class)
            .eq(HeronArticleVisual::getVersionId, versionId)
            .orderByAsc(HeronArticleVisual::getRole).orderByAsc(HeronArticleVisual::getSlotId).build());
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleVisual replace(long versionId, String slotId, String assetId, String caption, long actor) {
        HeronArticleVisual visual = visuals.selectOne(QueryBuilder.lambda(HeronArticleVisual.class)
            .eq(HeronArticleVisual::getVersionId, versionId).eq(HeronArticleVisual::getSlotId, slotId).build());
        if (visual == null) throw new HeronBusinessException(404, "article_visual_not_found", "视觉槽位不存在");
        if (assetId == null || assetId.isBlank()) {
            visual.setDecision("NONE");
            visual.setAssetId(null);
            visual.setStatus("SKIPPED");
        } else {
            visual.setDecision("LICENSED_IMAGE");
            visual.setAssetId(assetId.strip());
            visual.setStatus("PLANNED");
        }
        visual.setRightsStatus(assetId == null || assetId.isBlank() ? "NOT_REQUIRED_ORIGINAL" : "UNKNOWN");
        visual.setUpdateBy(actor);
        visual.setUpdateTime(LocalDateTime.now(ZoneOffset.UTC));
        visuals.updateById(visual);
        return visual;
    }

    private HeronArticleVisual insert(long projectId, long versionId, String slotId, String role, String decision,
                                      String assetId, String caption, String rightsStatus, String aigcStatus,
                                      ArticleDocument.ArticleVisual source, ArticlePlan plan, long actor, LocalDateTime now) {
        String kind = switch (decision == null ? "NONE" : decision) {
            case "LICENSED_IMAGE", "AUTHORIZED_IMAGE" -> decision;
            case "DATA_CARD" -> "DATA_CARD";
            case "ILLUSTRATION" -> "ILLUSTRATION";
            case "TYPOGRAPHIC_COVER" -> "TYPOGRAPHIC_COVER";
            default -> "NONE";
        };
        boolean cover = "COVER".equals(role);
        VisualSpec spec = new VisualSpec(VisualSpec.SCHEMA, "vis_" + slotId, role, kind,
            claimIds(source), null,
            new VisualSpec.Template(cover ? "toutiao-cover-data" : "toutiao-inline-data", policy.getTemplateVersion()),
            new VisualSpec.Canvas(cover ? policy.getCoverWidth() : policy.getInlineWidth(),
                cover ? policy.getCoverHeight() : policy.getInlineHeight()),
            new VisualSpec.Rights(rightsStatus == null ? "UNKNOWN" : rightsStatus),
            new VisualSpec.Aigc("ILLUSTRATION".equals(kind), aigcStatus == null ? "NONE" : aigcStatus),
            "NONE".equals(kind) ? List.of("NONE") : List.of("LICENSED_IMAGE", cover ? "TYPOGRAPHIC_COVER" : "NONE"));
        var artifact = artifacts.storeText(projectId, null, null, versionId, "VISUAL_SPEC",
            spec.toJson().toString(), "{\"slotId\":\"" + slotId + "\"}", actor);
        HeronArticleVisual row = new HeronArticleVisual();
        row.setId(IdUtil.getSnowflakeNextId());
        row.setVersionId(versionId);
        row.setSlotId(slotId);
        row.setRole(role);
        row.setDecision(kind);
        row.setSpecJson(spec.toJson().toString());
        row.setSpecArtifactId(artifact.getId());
        row.setAssetId(assetId);
        row.setRightsStatus(rightsStatus == null ? "UNKNOWN" : rightsStatus);
        row.setStatus("NONE".equals(kind) ? "SKIPPED" : "PLANNED");
        row.setCreateBy(actor);
        row.setUpdateBy(actor);
        row.setCreateTime(now);
        row.setUpdateTime(now);
        visuals.insert(row);
        return row;
    }

    private static List<String> claimIds(ArticleDocument.ArticleVisual source) {
        return source == null ? List.of() : List.of();
    }
}
