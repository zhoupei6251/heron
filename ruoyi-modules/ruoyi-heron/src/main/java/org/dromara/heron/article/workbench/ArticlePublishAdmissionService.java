package org.dromara.heron.article.workbench;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.ArticleQualityProperties;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronArticleVisual;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVisualMapper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * 图文真实发布的唯一质量/版本准入。Sandbox 不经过这里；自动与人工真实出口必须调用同一契约。
 */
@Service
@RequiredArgsConstructor
public class ArticlePublishAdmissionService {

    private final HeronArticleVersionMapper versions;
    private final HeronArticleProjectMapper projects;
    private final ArticleReviewService reviews;
    private final ArticleQualityProperties qualityPolicy;
    private final HeronArticleVisualMapper visuals;

    private static final Set<String> PUBLISHABLE_RIGHTS = Set.of(
        "ALLOWED", "LICENSED", "OWNED", "PUBLIC_DOMAIN", "AUTHORIZED", "GENERATED");

    public AdmissionDecision evaluate(long versionId, String expectedContentSha256, Channel channel) {
        HeronArticleVersion version = versions.selectById(versionId);
        if (version == null) {
            return denied(versionId, channel, "article_version_not_found", null);
        }
        String actualSha = DigestUtil.sha256Hex(Objects.toString(version.getContentSnapshot(), "")
            .getBytes(StandardCharsets.UTF_8));
        if (expectedContentSha256 == null || expectedContentSha256.isBlank()
            || !Objects.equals(version.getContentSha256(), expectedContentSha256)
            || !Objects.equals(actualSha, expectedContentSha256)) {
            return denied(versionId, channel, "article_publish_content_hash", null);
        }
        if (version.getProjectId() == null) {
            return denied(versionId, channel, "article_publish_project_missing", null);
        }
        HeronArticleProject project = projects.selectById(version.getProjectId());
        if (project == null || !Objects.equals(project.getLatestVersionId(), versionId)) {
            return denied(versionId, channel, "article_publish_version_not_current", null);
        }
        String visualBlock = visualBlockReason(versionId);
        if (visualBlock != null) {
            return denied(versionId, channel, visualBlock, null);
        }

        ArticleReviewService.QualityDecision quality = reviews.decision(versionId);
        if (!quality.publishAllowed()) {
            return denied(versionId, channel, "article_publish_quality_not_ready", quality);
        }
        if (channel == Channel.AUTOMATIC) {
            if (qualityPolicy == null || !qualityPolicy.enforce()) {
                return denied(versionId, channel, "article_publish_gate_not_enforced", quality);
            }
            if (!quality.allReviewersIndependent()) {
                return denied(versionId, channel, "article_publish_review_not_independent", quality);
            }
        }
        return new AdmissionDecision(versionId, channel, true, "PUBLISH_READY", "", quality);
    }

    public AdmissionDecision requireEligible(long versionId, String expectedContentSha256, Channel channel) {
        AdmissionDecision decision = evaluate(versionId, expectedContentSha256, channel);
        if (!decision.eligible()) {
            throw new HeronBusinessException(409, "article_publish_not_ready",
                "发布准入拒绝：" + decision.wouldBlockReason());
        }
        return decision;
    }

    /**
     * 发布前复核视觉版权：版本冻结后再换图、或旧数据没有权利状态时，不能只用“当时组包成功”放行。
     * 没有素材的槽位（NONE / TYPOGRAPHIC_COVER）不要求授权字段。
     */
    private String visualBlockReason(long versionId) {
        List<HeronArticleVisual> rows = visuals.selectList(QueryBuilder.lambda(HeronArticleVisual.class)
            .eq(HeronArticleVisual::getVersionId, versionId).build());
        for (HeronArticleVisual row : rows) {
            boolean hasAsset = row.getAssetId() != null && !row.getAssetId().isBlank();
            if (!hasAsset) continue;
            String rights = row.getRightsStatus() == null ? "UNKNOWN"
                : row.getRightsStatus().strip().toUpperCase(Locale.ROOT);
            if (!PUBLISHABLE_RIGHTS.contains(rights)) {
                return "article_publish_visual_rights_unknown";
            }
        }
        return null;
    }

    private static AdmissionDecision denied(long versionId, Channel channel, String reason,
                                            ArticleReviewService.QualityDecision quality) {
        String finalStatus = quality == null ? "NEEDS_REVIEW" : quality.finalStatus();
        if (quality != null && quality.publishAllowed()
            && ("article_publish_gate_not_enforced".equals(reason)
                || "article_publish_review_not_independent".equals(reason))) {
            finalStatus = "NEEDS_REVIEW";
        }
        return new AdmissionDecision(versionId, channel, false, finalStatus, reason, quality);
    }

    public enum Channel {
        MANUAL,
        AUTOMATIC
    }

    public record AdmissionDecision(long versionId, Channel channel, boolean eligible,
                                    String finalStatus, String wouldBlockReason,
                                    ArticleReviewService.QualityDecision quality) {
    }
}
