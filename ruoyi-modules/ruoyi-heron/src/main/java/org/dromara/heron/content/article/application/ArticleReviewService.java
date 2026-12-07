package org.dromara.heron.content.article.application;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.ArticleQualityProperties;
import org.dromara.heron.domain.HeronArticleReview;
import org.dromara.heron.domain.HeronArticleV2Audit;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.kernel.observability.RunMetrics;
import org.dromara.heron.persistence.mapper.HeronArticleReviewMapper;
import org.dromara.heron.persistence.mapper.HeronArticleV2AuditMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 事实链、编辑链、传播链分开保存，QualityDecision 只做合并。 */
@Service
@RequiredArgsConstructor
public class ArticleReviewService {

    private static final List<String> TYPES = List.of("FACT", "EDITORIAL", "PROPAGATION", "HUMAN");
    private static final List<String> DECISIONS = List.of("PASS", "CHANGES_REQUESTED", "REJECT", "UNCALIBRATED");
    private final HeronArticleReviewMapper reviews;
    private final HeronArticleVersionMapper versions;
    private final HeronArticleV2AuditMapper audits;
    private final ArticleQualityProperties qualityPolicy;

    @Autowired(required = false)
    private RunMetrics metrics;

    @Transactional(rollbackFor = Exception.class)
    public HeronArticleReview submit(long versionId, String reviewType, String reviewerIdentity,
                                     boolean independent, String decision, JsonNode issues,
                                     String contentSha256, long actor) {
        HeronArticleVersion version = versions.selectById(versionId);
        if (version == null) throw new HeronBusinessException(404, "article_version_not_found", "稿件版本不存在");
        String type = reviewType == null ? "" : reviewType.strip().toUpperCase();
        String verdict = decision == null ? "" : decision.strip().toUpperCase();
        if (!TYPES.contains(type) || !DECISIONS.contains(verdict)) {
            throw new HeronBusinessException(400, "article_review_invalid", "审稿类型或结论不合法");
        }
        if (reviewerIdentity == null || reviewerIdentity.isBlank() || reviewerIdentity.length() > 128) {
            throw new HeronBusinessException(400, "article_review_identity", "审稿身份不能为空");
        }
        String expected = version.getContentSha256();
        if (expected == null || contentSha256 == null || !expected.equals(contentSha256)
            || !expected.equals(DigestUtil.sha256Hex(version.getContentSnapshot().getBytes(StandardCharsets.UTF_8)))) {
            throw new HeronBusinessException(409, "article_review_hash", "审稿必须绑定当前版本 SHA，内容已变化");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronArticleReview row = new HeronArticleReview();
        row.setId(IdUtil.getSnowflakeNextId());
        row.setVersionId(versionId);
        row.setReviewType(type);
        row.setReviewerIdentity(reviewerIdentity.strip());
        row.setIndependent(independent);
        row.setDecision(verdict);
        row.setIssuesJson(issues == null ? "{}" : issues.toString());
        row.setContentSha256(expected);
        row.setCreateBy(actor);
        row.setUpdateBy(actor);
        row.setCreateTime(now);
        row.setUpdateTime(now);
        reviews.insert(row);
        return row;
    }

    public List<HeronArticleReview> list(long versionId) {
        return reviews.selectList(QueryBuilder.lambda(HeronArticleReview.class)
            .eq(HeronArticleReview::getVersionId, versionId)
            .orderByDesc(HeronArticleReview::getCreateTime).build());
    }

    public QualityDecision decision(long versionId) {
        HeronArticleVersion version = versions.selectById(versionId);
        if (version == null) throw new HeronBusinessException(404, "article_version_not_found", "稿件版本不存在");
        Map<String, HeronArticleReview> latest = new LinkedHashMap<>();
        for (HeronArticleReview review : list(versionId)) {
            latest.putIfAbsent(review.getReviewType(), review);
        }
        String deterministic = "UNKNOWN";
        HeronArticleV2Audit audit = audits.selectOne(QueryBuilder.lambda(HeronArticleV2Audit.class)
            .eq(HeronArticleV2Audit::getVersionId, versionId).build());
        if (audit != null) deterministic = audit.getStatus();
        String fact = status(latest.get("FACT"));
        String editorial = status(latest.get("EDITORIAL"));
        String propagation = status(latest.get("PROPAGATION"));
        String human = status(latest.get("HUMAN"));
        boolean factIndependent = latest.get("FACT") != null
            && Boolean.TRUE.equals(latest.get("FACT").getIndependent());
        boolean editorialIndependent = latest.get("EDITORIAL") != null
            && Boolean.TRUE.equals(latest.get("EDITORIAL").getIndependent());
        // 只有事实与编辑两条必需链都独立，才够格自动发布；PROPAGATION 由账号策略单列。
        boolean enforce = qualityPolicy != null && qualityPolicy.enforce();
        boolean allReviewersIndependent = factIndependent && editorialIndependent;
        if (enforce && !allReviewersIndependent && metrics != null) {
            if (!factIndependent) metrics.independentReviewMissing("FACT");
            if (!editorialIndependent) metrics.independentReviewMissing("EDITORIAL");
        }
        boolean propagationUncalibrated = "UNCALIBRATED".equals(propagation) || "MISSING".equals(propagation);

        boolean basePass = "PASS".equals(deterministic) && "PASS".equals(fact) && "PASS".equals(editorial);
        boolean shadowBlocked = basePass && !allReviewersIndependent;
        String finalStatus;
        if ("FAIL".equals(deterministic) || "REJECT".equals(fact) || "REJECT".equals(human)) {
            finalStatus = "NO_PUBLISH";
        } else if ("CHANGES_REQUESTED".equals(editorial) || "CHANGES_REQUESTED".equals(human)) {
            finalStatus = "NEEDS_REVISION";
        } else if (basePass && (!enforce || allReviewersIndependent)) {
            finalStatus = "PUBLISH_READY";
        } else {
            finalStatus = "NEEDS_REVIEW";
        }
        boolean publishAllowed = "PUBLISH_READY".equals(finalStatus);
        return new QualityDecision(versionId, version.getContentSha256(), deterministic, fact, editorial,
            propagation, human, finalStatus, publishAllowed, propagationUncalibrated, allReviewersIndependent,
            qualityPolicy == null ? "LEGACY" : qualityPolicy.getPublishGateMode(), shadowBlocked);
    }

    private static String status(HeronArticleReview review) {
        return review == null ? "MISSING" : review.getDecision();
    }

    public record QualityDecision(long versionId, String contentSha256, String deterministic,
                                  String fact, String editorial, String propagation, String human,
                                  String finalStatus, boolean publishAllowed, boolean propagationUncalibrated,
                                  boolean allReviewersIndependent, String publishGateMode,
                                  boolean shadowBlocked) {
    }
}
