package org.dromara.heron.content.publish.toutiao;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.ArticlePublishProperties;
import org.dromara.heron.content.article.application.ArticleArtifactService;
import org.dromara.heron.content.article.application.ArticlePublishAdmissionService;
import org.dromara.heron.content.article.v2.ArticleDocument;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronArticlePublication;
import org.dromara.heron.domain.HeronArticlePublishAttempt;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticlePublicationMapper;
import org.dromara.heron.persistence.mapper.HeronArticlePublishAttemptMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Prepare / Submit / Reconcile / Resolve；UNKNOWN 不自动重发。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArticlePublishService {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final HeronArticlePublishAttemptMapper attempts;
    private final HeronArticlePublicationMapper publications;
    private final HeronArticleVersionMapper versions;
    private final HeronArticleProjectMapper projects;
    private final ArticlePublishAdmissionService admission;
    private final ArticleArtifactService artifacts;
    private final ArticlePublishTransport transport;
    private final ArticlePublishProperties policy;

    @Transactional(rollbackFor = Exception.class)
    public HeronArticlePublishAttempt prepare(long versionId, String accountAlias, long actor) {
        HeronArticleVersion version = version(versionId);
        if (version.getProjectId() == null) throw new HeronBusinessException(409, "article_publish_project", "旧版稿件没有 V2 项目");
        HeronArticleProject project = projects.selectById(version.getProjectId());
        if (project == null) throw new HeronBusinessException(404, "article_project_not_found", "图文项目不存在");
        admission.requireEligible(versionId, version.getContentSha256(),
            ArticlePublishAdmissionService.Channel.MANUAL);
        ArticleDocument document = ArticleDocument.fromLegacy(JSON.readTree(version.getContentSnapshot()));
        if (document.title().isBlank() || document.cover() == null || !document.cover().hasAsset()) {
            throw new HeronBusinessException(409, "article_publish_payload", "发布载荷缺少标题或可发布封面");
        }
        String payloadHash = payloadHash(document, accountAlias);
        String requestId = UUID.nameUUIDFromBytes((version.getProjectId() + "|" + versionId + "|"
            + accountAlias + "|" + payloadHash).getBytes(StandardCharsets.UTF_8)).toString();
        HeronArticlePublishAttempt existing = attempts.selectOne(QueryBuilder.lambda(HeronArticlePublishAttempt.class)
            .eq(HeronArticlePublishAttempt::getRequestId, requestId).build());
        if (existing != null) return existing;
        var artifact = artifacts.storeText(version.getProjectId(), null, null, versionId, "PUBLISH_PAYLOAD",
            JSON.createObjectNode().put("accountAlias", accountAlias).put("payloadHash", payloadHash)
                .set("article", document.toLegacy()).toString(),
            "{\"requestId\":\"" + requestId + "\"}", actor);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronArticlePublishAttempt row = new HeronArticlePublishAttempt();
        row.setId(IdUtil.getSnowflakeNextId());
        row.setProjectId(version.getProjectId());
        row.setVersionId(versionId);
        row.setRequestId(requestId);
        row.setAccountAlias(accountAlias);
        row.setStatus("PREPARED");
        row.setPayloadHash(payloadHash);
        row.setTitle(document.title());
        row.setReceiptArtifactId(artifact.getId());
        row.setPreparedAt(now);
        row.setCreateBy(actor);
        row.setUpdateBy(actor);
        row.setCreateTime(now);
        row.setUpdateTime(now);
        attempts.insert(row);
        return row;
    }

    public HeronArticlePublishAttempt get(long attemptId) {
        HeronArticlePublishAttempt attempt = attempts.selectById(attemptId);
        if (attempt == null) throw new HeronBusinessException(404, "article_publish_not_found", "发布尝试不存在");
        return attempt;
    }

    public List<HeronArticlePublishAttempt> list(long projectId) {
        return attempts.selectList(QueryBuilder.lambda(HeronArticlePublishAttempt.class)
            .eq(HeronArticlePublishAttempt::getProjectId, projectId)
            .orderByDesc(HeronArticlePublishAttempt::getCreateTime).build());
    }

    /** 只调用一次外部 worker；结果无法确认时进入 UNKNOWN，不因超时自动重发。 */
    public HeronArticlePublishAttempt submit(long attemptId, long actor) {
        HeronArticlePublishAttempt attempt = get(attemptId);
        if (!"PREPARED".equals(attempt.getStatus())) {
            throw new HeronBusinessException(409, "article_publish_state", "只有 PREPARED 可提交，当前：" + attempt.getStatus());
        }
        HeronArticleVersion version = version(attempt.getVersionId());
        ArticleDocument document = ArticleDocument.fromLegacy(JSON.readTree(version.getContentSnapshot()));
        admission.requireEligible(version.getId(), version.getContentSha256(),
            ArticlePublishAdmissionService.Channel.MANUAL);
        verifyAttemptPayload(attempt, document);
        transport.preflight(attempt.getAccountAlias());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronArticlePublishAttempt patch = new HeronArticlePublishAttempt();
        patch.setStatus("SUBMITTING");
        patch.setSubmittedAt(now);
        patch.setUpdateBy(actor);
        patch.setUpdateTime(now);
        int changed = attempts.update(patch, QueryBuilder.lambda(HeronArticlePublishAttempt.class)
            .eq(HeronArticlePublishAttempt::getId, attemptId)
            .eq(HeronArticlePublishAttempt::getStatus, "PREPARED").build());
        if (changed != 1) throw new HeronBusinessException(409, "article_publish_race", "发布尝试已被其他请求提交");
        try {
            ArticlePublishTransport.Result result = transport.submit(attemptId, attempt.getAccountAlias(),
                attempt.getTitle(), attempt.getPayloadHash(), document, false);
            return settle(attempt, result, actor);
        } catch (HeronBusinessException e) {
            if (e.getStatus() == 503) {
                return markUnknown(attemptId, null, actor);
            }
            markFailed(attemptId, e.getCode(), actor);
            throw e;
        } catch (RuntimeException e) {
            log.warn("图文发布回执不可确认 attemptId={} reason={}", attemptId, e.getClass().getSimpleName());
            return markUnknown(attemptId, null, actor);
        }
    }

    public HeronArticlePublishAttempt reconcile(long attemptId, long actor) {
        if (!policy.isReconcileEnabled()) {
            throw new HeronBusinessException(503, "article_reconcile_disabled", "发布对账未开启");
        }
        HeronArticlePublishAttempt attempt = get(attemptId);
        if (!"UNKNOWN".equals(attempt.getStatus()) && !"SUBMITTING".equals(attempt.getStatus())) {
            throw new HeronBusinessException(409, "article_publish_state", "只有 UNKNOWN 或 SUBMITTING 可对账");
        }
        HeronArticleVersion version = version(attempt.getVersionId());
        ArticleDocument document = ArticleDocument.fromLegacy(JSON.readTree(version.getContentSnapshot()));
        // 对账不是新提交，但载荷已变化时必须交人工处理，不能拿新正文查询旧 requestId。
        verifyAttemptPayload(attempt, document);
        transport.preflight(attempt.getAccountAlias());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronArticlePublishAttempt patch = new HeronArticlePublishAttempt();
        patch.setStatus("RECONCILING");
        patch.setUpdateBy(actor);
        patch.setUpdateTime(now);
        attempts.update(patch, QueryBuilder.lambda(HeronArticlePublishAttempt.class)
            .eq(HeronArticlePublishAttempt::getId, attemptId)
            .eq(HeronArticlePublishAttempt::getStatus, attempt.getStatus()).build());
        try {
            ArticlePublishTransport.Result result = transport.submit(attemptId, attempt.getAccountAlias(),
                attempt.getTitle(), attempt.getPayloadHash(), document, true);
            if ("published".equals(result.status())) return settle(attempt, result, actor);
            return markUnknown(attemptId, result, actor);
        } catch (RuntimeException e) {
            log.warn("图文发布对账未确认 attemptId={} reason={}", attemptId, e.getClass().getSimpleName());
            return markUnknown(attemptId, null, actor);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronArticlePublishAttempt resolve(long attemptId, boolean published, String externalId,
                                               String url, String reason, long actor) {
        if (reason == null || reason.strip().length() < 4) {
            throw new HeronBusinessException(400, "article_resolve_reason", "人工处置必须写明原因");
        }
        HeronArticlePublishAttempt attempt = get(attemptId);
        if (!List.of("UNKNOWN", "SUBMITTING", "FAILED", "RECONCILING").contains(attempt.getStatus())) {
            throw new HeronBusinessException(409, "article_publish_state", "当前状态不支持人工 Resolve");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (published) {
            if (externalId == null || !externalId.matches("[1-9][0-9]{7,24}") || !official(url, externalId)) {
                throw new HeronBusinessException(400, "article_resolve_external", "已发布必须有匹配的 official URL 与 externalId");
            }
            createPublication(attempt, externalId, url, now, actor);
        }
        HeronArticlePublishAttempt patch = new HeronArticlePublishAttempt();
        patch.setId(attemptId);
        patch.setStatus(published ? "PUBLISHED" : "NOT_PUBLISHED");
        patch.setExternalId(externalId);
        patch.setResolvedAt(now);
        patch.setResolveReason(reason.strip());
        patch.setUpdateBy(actor);
        patch.setUpdateTime(now);
        attempts.updateById(patch);
        return attempts.selectById(attemptId);
    }

    private HeronArticlePublishAttempt settle(HeronArticlePublishAttempt attempt, ArticlePublishTransport.Result result,
                                              long actor) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        var receipt = artifacts.storeText(attempt.getProjectId(), null, null, attempt.getVersionId(),
            "PUBLISH_RECEIPT", result.receiptJson(), "{\"status\":\"" + result.status() + "\"}", actor);
        HeronArticlePublishAttempt patch = new HeronArticlePublishAttempt();
        patch.setId(attempt.getId());
        patch.setReceiptArtifactId(receipt.getId());
        patch.setUpdateBy(actor);
        patch.setUpdateTime(now);
        if ("published".equals(result.status())) {
            String externalId = externalId(result.url());
            patch.setStatus("PUBLISHED");
            patch.setExternalId(externalId);
            attempts.updateById(patch);
            createPublication(attempt, externalId, result.url(), now, actor);
        } else if ("failed".equals(result.status()) || "need_reauth".equals(result.status())) {
            patch.setStatus("FAILED");
            patch.setErrorCode(result.code() == null ? "worker_failed" : result.code());
            attempts.updateById(patch);
        } else {
            patch.setStatus("UNKNOWN");
            patch.setErrorCode(result.code());
            attempts.updateById(patch);
        }
        return attempts.selectById(attempt.getId());
    }

    private HeronArticlePublishAttempt markUnknown(long attemptId, ArticlePublishTransport.Result result, long actor) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronArticlePublishAttempt patch = new HeronArticlePublishAttempt();
        patch.setId(attemptId);
        patch.setStatus("UNKNOWN");
        patch.setUpdateBy(actor);
        patch.setUpdateTime(now);
        if (result != null && result.code() != null) patch.setErrorCode(result.code());
        attempts.updateById(patch);
        return attempts.selectById(attemptId);
    }

    private void markFailed(long attemptId, String code, long actor) {
        HeronArticlePublishAttempt patch = new HeronArticlePublishAttempt();
        patch.setId(attemptId);
        patch.setStatus("FAILED");
        patch.setErrorCode(code);
        patch.setUpdateBy(actor);
        patch.setUpdateTime(LocalDateTime.now(ZoneOffset.UTC));
        attempts.updateById(patch);
    }

    private void createPublication(HeronArticlePublishAttempt attempt, String externalId, String url,
                                   LocalDateTime publishedAt, long actor) {
        HeronArticlePublication existing = publications.selectOne(QueryBuilder.lambda(HeronArticlePublication.class)
            .eq(HeronArticlePublication::getAccountId, attempt.getAccountAlias())
            .eq(HeronArticlePublication::getExternalId, externalId).build());
        if (existing != null) return;
        HeronArticlePublication publication = new HeronArticlePublication();
        publication.setId(IdUtil.getSnowflakeNextId());
        publication.setProjectId(attempt.getProjectId());
        publication.setVersionId(attempt.getVersionId());
        publication.setAccountId(attempt.getAccountAlias());
        publication.setExternalId(externalId);
        publication.setUrl(url);
        publication.setPublishedAt(publishedAt);
        publication.setRawReceiptArtifactId(attempt.getReceiptArtifactId());
        publication.setCreateBy(actor);
        publication.setUpdateBy(actor);
        publication.setCreateTime(publishedAt);
        publication.setUpdateTime(publishedAt);
        publications.insert(publication);
    }

    private static String payloadHash(ArticleDocument document, String accountAlias) {
        return DigestUtil.sha256Hex((document.canonicalJson() + "\n" + accountAlias + "\n"
            + document.title()).getBytes(StandardCharsets.UTF_8));
    }

    private static void verifyAttemptPayload(HeronArticlePublishAttempt attempt, ArticleDocument document) {
        String currentHash = payloadHash(document, attempt.getAccountAlias());
        if (!Objects.equals(attempt.getPayloadHash(), currentHash)
            || !Objects.equals(attempt.getTitle(), document.title())) {
            throw new HeronBusinessException(409, "article_publish_payload_changed",
                "prepare 后稿件内容已变化，必须重新准备发布载荷");
        }
    }

    private HeronArticleVersion version(long versionId) {
        HeronArticleVersion version = versions.selectById(versionId);
        if (version == null) throw new HeronBusinessException(404, "article_version_not_found", "稿件版本不存在");
        return version;
    }

    private static String externalId(String url) {
        var matcher = java.util.regex.Pattern.compile("^https://www\\.toutiao\\.com/article/([1-9][0-9]{7,24})/?$")
            .matcher(url == null ? "" : url);
        if (!matcher.matches()) throw new HeronBusinessException(503, "toutiao_worker_unverified", "官方文章 URL 不合法");
        return matcher.group(1);
    }

    private static boolean official(String url, String externalId) {
        try {
            URI parsed = URI.create(url);
            return "https".equals(parsed.getScheme()) && "www.toutiao.com".equals(parsed.getHost())
                && parsed.getPort() == -1 && parsed.getUserInfo() == null && parsed.getRawQuery() == null
                && parsed.getRawFragment() == null
                && parsed.getRawPath().matches("/article/" + externalId + "/?");
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
