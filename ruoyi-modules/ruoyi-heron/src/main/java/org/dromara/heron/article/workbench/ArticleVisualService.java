package org.dromara.heron.article.workbench;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.ArticleVisualProperties;
import org.dromara.heron.article.claim.ArticleClaim;
import org.dromara.heron.article.claim.ArticleDocument;
import org.dromara.heron.article.claim.ArticlePlan;
import org.dromara.heron.article.claim.ClaimLedger;
import org.dromara.heron.article.claim.VisualSpec;
import org.dromara.heron.article.publish.ArticleSandboxPublisher;
import org.dromara.heron.domain.HeronArticleArtifact;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronArticleVisual;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.kernel.artifact.ImageInspector;
import org.dromara.heron.persistence.mapper.HeronArticleVisualMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
        return plan(projectId, versionId, document, plan, null, actor);
    }

    /**
     * @param ledger Claim 账本；提供时视觉规格会引用所在段落的数字/日期/引语 Claim，便于换图时复核
     */
    @Transactional(rollbackFor = Exception.class)
    public List<HeronArticleVisual> plan(long projectId, long versionId, ArticleDocument document,
                                         ArticlePlan plan, ClaimLedger ledger, long actor) {
        if (document == null) throw new HeronBusinessException(400, "article_visual_document", "缺少 ArticleDocument");
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        visuals.delete(QueryBuilder.lambda(HeronArticleVisual.class)
            .eq(HeronArticleVisual::getVersionId, versionId).build());
        Map<String, ArticleDocument.ArticleVisual> byVisualId = new LinkedHashMap<>();
        document.visuals().forEach(visual -> byVisualId.put(visual.visualId(), visual));
        Map<String, ArticleDocument.ArticleVisual> bySlot = new LinkedHashMap<>();
        document.visuals().forEach(visual -> bySlot.put(visual.slotId(), visual));
        Map<String, List<String>> claimsByBlock = claimsByBlock(ledger);
        List<HeronArticleVisual> result = new ArrayList<>();
        ArticleDocument.ArticleVisual cover = document.cover();
        if (cover == null) {
            result.add(insert(projectId, versionId, "cover", "COVER", "TYPOGRAPHIC_COVER",
                null, "", "NOT_REQUIRED_ORIGINAL", "NONE", null, claimsByBlock.get("title"), plan, actor, now));
        } else {
            result.add(insert(projectId, versionId, cover.slotId(), "COVER", cover.decision(),
                cover.assetId(), cover.caption(), cover.rightsStatus(), cover.aigcStatus(), cover,
                claimsByBlock.get("title"), plan, actor, now));
        }
        for (ArticleDocument.ArticleBlock block : document.bodyBlocks()) {
            ArticleDocument.ArticleVisual visual = block.visualId() == null ? null : byVisualId.get(block.visualId());
            if (visual == null) {
                // 兼容旧数据：有些模型把槽位 ID 直接写成 blockId。
                visual = bySlot.get(block.blockId());
            }
            if (visual == null) {
                result.add(insert(projectId, versionId, block.blockId(), "INLINE", "NONE",
                    null, "", "NOT_REQUIRED_ORIGINAL", "NONE", null,
                    claimsByBlock.get(block.blockId()), plan, actor, now));
            } else {
                result.add(insert(projectId, versionId, block.blockId(), "INLINE", visual.decision(),
                    visual.assetId(), visual.caption(), visual.rightsStatus(), visual.aigcStatus(), visual,
                    claimsByBlock.get(block.blockId()), plan, actor, now));
            }
        }
        return result;
    }

    /** 视觉只引用所在段落的“事实 Claim”，块级覆盖 Claim 不作为图片依据。 */
    private static Map<String, List<String>> claimsByBlock(ClaimLedger ledger) {
        if (ledger == null) return Map.of();
        Map<String, List<String>> result = new LinkedHashMap<>();
        for (ArticleClaim claim : ledger.claims()) {
            if (ArticleClaim.TYPE_BLOCK_COVERAGE.equals(claim.type())) continue;
            result.computeIfAbsent(claim.blockId(), key -> new ArrayList<>()).add(claim.claimId());
        }
        return result;
    }

    public List<HeronArticleVisual> list(long versionId) {
        return visuals.selectList(QueryBuilder.lambda(HeronArticleVisual.class)
            .eq(HeronArticleVisual::getVersionId, versionId)
            .orderByAsc(HeronArticleVisual::getRole).orderByAsc(HeronArticleVisual::getSlotId).build());
    }

    /** 只预览当前版本、当前任务实际冻结的图。手工修订和未冻结稿不借用其他版本的图片。 */
    public List<PreviewImage> previewImages(HeronArticleVersion version) {
        if (version.getProjectId() == null || version.getProductionTaskId() == null) return List.of();
        var render = artifacts.latest(version.getId(), "RENDER");
        if (render == null) return List.of();
        if (!version.getProjectId().equals(render.getProjectId()) || !version.getId().equals(render.getVersionId())
            || !version.getProductionTaskId().equals(render.getTaskId())) {
            throw new HeronBusinessException(409, "article_bundle_identity", "预览包与稿件所属项目、版本或任务不一致");
        }
        if (version.getContentSnapshot() == null || !DigestUtil.sha256Hex(version.getContentSnapshot()).equals(version.getContentSha256())
            || render.getBytes() == null || render.getBytes() > ArticleSandboxPublisher.MAX_BUNDLE_BYTES) {
            throw new HeronBusinessException(409, "article_preview_invalid", "预览稿件指纹不一致或冻结包超限");
        }
        var images = ArticleSandboxPublisher.validatedImages(artifacts.read(render.getId()), render.getSha256(), version.getContentSha256());
        return images.stream().map(PreviewImage::from).toList();
    }

    /** 内联受控的位图，避免浏览器外链图库。只返回署名需要的字段，不下发下载链接、生成提示词和内部证据。 */
    public record PreviewImage(String assetId, String dataUrl, String provider, String title, String creator,
                               String creatorUrl, String sourcePageUrl, String license, String licenseUrl,
                               String attributionText, String rightsStatus, boolean aiGenerated) {
        static PreviewImage from(ArticleSandboxPublisher.ArchiveImage image) {
            var meta = image.metadata();
            String mediaType = ImageInspector.inspect(image.bytes()).mediaType();
            if (!mediaType.equals(meta.path("media_type").asString(""))) {
                throw new HeronBusinessException(409, "article_preview_invalid", "冻结图片与清单中的格式不一致");
            }
            String dataUrl = "data:" + mediaType + ";base64," + Base64.getEncoder().encodeToString(image.bytes());
            return new PreviewImage(meta.path("id").asString(), dataUrl, meta.path("provider").asString(""),
                meta.path("title").asString(""), meta.path("creator").asString(""), meta.path("creator_url").asString(""),
                meta.path("source_page_url").asString(""), meta.path("license").asString(""), meta.path("license_url").asString(""),
                meta.path("attribution_text").asString(""), meta.path("rights_status").asString("UNKNOWN"),
                meta.path("ai_generated").asBoolean(false));
        }
    }

    /**
     * 换图：保留原视觉规格中的 claimIds，重新绑定素材与授权状态。
     *
     * <p>授权未知的素材不能进入发布链；caption 为空会让读者无法判断图片与事实的关系，
     * 因此换图时一并拒绝。调用方可通过 6 参重载显式给出来源授权结论。
     */
    @Transactional(rollbackFor = Exception.class)
    public HeronArticleVisual replace(long versionId, String slotId, String assetId, String caption, long actor) {
        return replace(versionId, slotId, assetId, caption, null, actor);
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleVisual replace(long versionId, String slotId, String assetId, String caption,
                                      String rightsStatus, long actor) {
        HeronArticleVisual visual = visuals.selectOne(QueryBuilder.lambda(HeronArticleVisual.class)
            .eq(HeronArticleVisual::getVersionId, versionId).eq(HeronArticleVisual::getSlotId, slotId).build());
        if (visual == null) throw new HeronBusinessException(404, "article_visual_not_found", "视觉槽位不存在");
        if (assetId == null || assetId.isBlank()) {
            visual.setDecision("NONE");
            visual.setAssetId(null);
            visual.setStatus("SKIPPED");
            visual.setRightsStatus("NOT_REQUIRED_ORIGINAL");
            visual.setSpecJson(updateSpec(visual.getSpecJson(), null, "NOT_REQUIRED_ORIGINAL", "").toString());
        } else {
            String cleanAsset = assetId.strip();
            String cleanCaption = caption == null ? "" : caption.strip();
            if (cleanCaption.isEmpty()) {
                throw new HeronBusinessException(400, "article_visual_caption", "换图必须提供说明文字");
            }
            String rights = normalizeRights(rightsStatus == null ? rightsFromArtifact(cleanAsset) : rightsStatus);
            if ("UNKNOWN".equals(rights)) {
                throw new HeronBusinessException(409, "article_visual_rights_unknown",
                    "素材授权状态未知，不能进入发布链：" + cleanAsset);
            }
            visual.setDecision("LICENSED_IMAGE");
            visual.setAssetId(cleanAsset);
            visual.setStatus("PLANNED");
            visual.setRightsStatus(rights);
            visual.setSpecJson(updateSpec(visual.getSpecJson(), cleanAsset, rights, cleanCaption).toString());
        }
        visual.setUpdateBy(actor);
        visual.setUpdateTime(LocalDateTime.now(ZoneOffset.UTC));
        visuals.updateById(visual);
        return visual;
    }

    private String rightsFromArtifact(String assetId) {
        try {
            HeronArticleArtifact artifact = artifacts.get(Long.parseLong(assetId));
            if (artifact == null || artifact.getMetadataJson() == null) return "UNKNOWN";
            tools.jackson.databind.JsonNode metadata = JSON.readTree(artifact.getMetadataJson());
            return metadata.path("rightsStatus").asString("UNKNOWN");
        } catch (NumberFormatException e) {
            return "UNKNOWN";
        } catch (RuntimeException e) {
            throw new HeronBusinessException(422, "article_visual_metadata", "素材元数据不可读：" + assetId, e);
        }
    }

    private static String normalizeRights(String rights) {
        if (rights == null || rights.isBlank()) return "UNKNOWN";
        String value = rights.strip().toUpperCase(java.util.Locale.ROOT);
        return Set.of("ALLOWED", "LICENSED", "OWNED", "PUBLIC_DOMAIN", "AUTHORIZED", "GENERATED").contains(value)
            ? value : "UNKNOWN";
    }

    private tools.jackson.databind.node.ObjectNode updateSpec(String specJson, String assetId, String rights,
                                                              String caption) {
        tools.jackson.databind.node.ObjectNode spec;
        try {
            spec = specJson == null || specJson.isBlank()
                ? JSON.createObjectNode() : (tools.jackson.databind.node.ObjectNode) JSON.readTree(specJson);
        } catch (RuntimeException e) {
            throw new HeronBusinessException(422, "article_visual_spec_invalid", "视觉规格不可读", e);
        }
        spec.put("assetId", assetId == null ? "" : assetId);
        spec.put("caption", caption == null ? "" : caption);
        spec.putObject("rights").put("status", rights);
        return spec;
    }

    private HeronArticleVisual insert(long projectId, long versionId, String slotId, String role, String decision,
                                      String assetId, String caption, String rightsStatus, String aigcStatus,
                                      ArticleDocument.ArticleVisual source, List<String> claimIds,
                                      ArticlePlan plan, long actor, LocalDateTime now) {
        String kind = switch (decision == null ? "NONE" : decision) {
            case "LICENSED_IMAGE", "AUTHORIZED_IMAGE" -> decision;
            case "DATA_CARD" -> "DATA_CARD";
            case "ILLUSTRATION" -> "ILLUSTRATION";
            case "TYPOGRAPHIC_COVER" -> "TYPOGRAPHIC_COVER";
            default -> "NONE";
        };
        boolean cover = "COVER".equals(role);
        // 数据卡必须能回指事实 Claim；空 Claim 的数据卡只是装饰，不能进入发布链。
        if ("DATA_CARD".equals(kind) && (claimIds == null || claimIds.isEmpty())) {
            throw new HeronBusinessException(409, "article_visual_claim_missing",
                "数据卡必须绑定至少一条事实 Claim：" + slotId);
        }
        VisualSpec spec = new VisualSpec(VisualSpec.SCHEMA, "vis_" + slotId, role, kind,
            claimIds == null ? List.of() : claimIds, null,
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

    private static final tools.jackson.databind.json.JsonMapper JSON =
        tools.jackson.databind.json.JsonMapper.builder().build();
}
