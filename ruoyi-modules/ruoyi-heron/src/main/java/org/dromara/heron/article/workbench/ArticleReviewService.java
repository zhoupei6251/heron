package org.dromara.heron.article.workbench;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.ArticleQualityProperties;
import org.dromara.heron.domain.HeronArticleReview;
import org.dromara.heron.domain.HeronArticleClaimAudit;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.kernel.observability.RunMetrics;
import org.dromara.heron.persistence.mapper.HeronArticleReviewMapper;
import org.dromara.heron.persistence.mapper.HeronArticleClaimAuditMapper;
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
import java.util.Objects;

/** 事实链、编辑链、传播链分开保存，QualityDecision 只做合并。 */
@Service
@RequiredArgsConstructor
public class ArticleReviewService {

    private static final List<String> TYPES = List.of("FACT", "EDITORIAL", "PROPAGATION", "HUMAN");
    private static final List<String> DECISIONS = List.of("PASS", "CHANGES_REQUESTED", "REJECT", "UNCALIBRATED");
    private final HeronArticleReviewMapper reviews;
    private final HeronArticleVersionMapper versions;
    private final HeronArticleClaimAuditMapper audits;
    private final ArticleQualityProperties qualityPolicy;

    @Autowired(required = false)
    private RunMetrics metrics;

    /** 人工审稿身份只能来自登录上下文；客户端不能声明审稿人或独立标志。 */
    @Transactional(rollbackFor = Exception.class)
    public HeronArticleReview submitHumanReview(long versionId, String reviewType, String decision,
                                                JsonNode issues, String contentSha256, long actor) {
        return persist(versionId, reviewType, "user:" + actor, "HUMAN", actor > 0,
            decision, issues, contentSha256, actor);
    }

    /** 模型审稿使用实际请求模型；不可用时明确落 SYSTEM/非独立，不能伪装成 PASS。 */
    @Transactional(rollbackFor = Exception.class)
    public HeronArticleReview submitModelReview(long versionId, String reviewType, String reviewerModel,
                                                String decision, JsonNode issues, String contentSha256, long actor) {
        String model = reviewerModel == null ? "" : reviewerModel.strip();
        return model.isEmpty()
            ? persist(versionId, reviewType, "system:semantic-unavailable", "SYSTEM", false,
                decision, issues, contentSha256, actor)
            : persist(versionId, reviewType, "model:" + model, "MODEL", true,
                decision, issues, contentSha256, actor);
    }

    /** 确定性投影和历史审稿只提供证据，不取得独立模型/人工资格。 */
    @Transactional(rollbackFor = Exception.class)
    public HeronArticleReview submitSystemReview(long versionId, String reviewType, String reviewerIdentity,
                                                 String decision, JsonNode issues, String contentSha256, long actor) {
        return persist(versionId, reviewType, reviewerIdentity, "SYSTEM", false,
            decision, issues, contentSha256, actor);
    }

    private HeronArticleReview persist(long versionId, String reviewType, String reviewerIdentity, String origin,
                                       boolean eligibleIndependent, String decision, JsonNode issues,
                                       String contentSha256, long actor) {
        HeronArticleVersion version = versions.selectById(versionId);
        if (version == null) throw new HeronBusinessException(404, "article_version_not_found", "稿件版本不存在");
        String type = reviewType == null ? "" : reviewType.strip().toUpperCase();
        String verdict = decision == null ? "" : decision.strip().toUpperCase();
        if (!TYPES.contains(type) || !DECISIONS.contains(verdict)) {
            throw new HeronBusinessException(400, "article_review_invalid", "审稿类型或结论不合法");
        }
        if (reviewerIdentity == null || reviewerIdentity.isBlank() || reviewerIdentity.strip().length() > 128) {
            throw new HeronBusinessException(400, "article_review_identity", "服务端审稿身份不合法");
        }
        String identity = reviewerIdentity.strip();
        String expected = version.getContentSha256();
        if (expected == null || contentSha256 == null || !expected.equals(contentSha256)
            || !expected.equals(DigestUtil.sha256Hex(Objects.toString(version.getContentSnapshot(), "")
                .getBytes(StandardCharsets.UTF_8)))) {
            throw new HeronBusinessException(409, "article_review_hash", "审稿必须绑定当前版本 SHA，内容已变化");
        }
        String author = Objects.toString(version.getAuthorIdentity(), "");
        boolean independent = eligibleIndependent && !author.isBlank() && !author.equals(identity);
        if (independent && ("FACT".equals(type) || "EDITORIAL".equals(type))) {
            // 同一身份不能通过连续提交两个类型，制造两条表面独立的审稿链。
            independent = list(versionId).stream().noneMatch(existing ->
                Objects.equals(existing.getContentSha256(), expected)
                    && Objects.equals(existing.getReviewerIdentity(), identity)
                    && !Objects.equals(existing.getReviewType(), type)
                    && ("FACT".equals(existing.getReviewType()) || "EDITORIAL".equals(existing.getReviewType())));
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronArticleReview row = new HeronArticleReview();
        row.setId(IdUtil.getSnowflakeNextId());
        row.setVersionId(versionId);
        row.setReviewType(type);
        row.setReviewerIdentity(identity);
        row.setReviewOrigin(origin);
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
            if (version.getContentSha256() != null
                && Objects.equals(version.getContentSha256(), review.getContentSha256())) {
                latest.putIfAbsent(review.getReviewType(), review);
            }
        }
        String deterministic = "UNKNOWN";
        HeronArticleClaimAudit audit = audits.selectOne(QueryBuilder.lambda(HeronArticleClaimAudit.class)
            .eq(HeronArticleClaimAudit::getVersionId, versionId).build());
        if (audit != null) deterministic = audit.getStatus();
        String fact = status(latest.get("FACT"));
        String editorial = status(latest.get("EDITORIAL"));
        String propagation = status(latest.get("PROPAGATION"));
        String human = status(latest.get("HUMAN"));
        HeronArticleReview factReview = latest.get("FACT");
        HeronArticleReview editorialReview = latest.get("EDITORIAL");
        boolean factIndependent = independent(version, factReview);
        boolean editorialIndependent = independent(version, editorialReview);
        boolean distinctReviewers = factReview != null && editorialReview != null
            && !Objects.equals(factReview.getReviewerIdentity(), editorialReview.getReviewerIdentity());
        // FACT/EDITORIAL 必须各自独立于作者，且不能由同一个身份连续盖章。
        boolean enforce = qualityPolicy != null && qualityPolicy.enforce();
        boolean allReviewersIndependent = factIndependent && editorialIndependent && distinctReviewers;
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

    private static boolean independent(HeronArticleVersion version, HeronArticleReview review) {
        if (review == null || !Boolean.TRUE.equals(review.getIndependent())
            || !("MODEL".equals(review.getReviewOrigin()) || "HUMAN".equals(review.getReviewOrigin()))) {
            return false;
        }
        String author = Objects.toString(version.getAuthorIdentity(), "");
        return !author.isBlank() && !author.equals(review.getReviewerIdentity());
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
