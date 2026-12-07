package org.dromara.heron.content.article.application;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.heron.config.properties.ArticleQualityProperties;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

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
