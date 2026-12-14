package org.dromara.heron.article.workbench;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronArticleWork;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.article.pipeline.ArticleMarkdown;
import org.dromara.heron.domain.bo.ArticleMarkdownBo;
import org.dromara.heron.domain.bo.ArticleReviewBo;
import org.dromara.heron.domain.bo.ArticleVersionBo;
import org.dromara.heron.domain.vo.ArticleVersionVo;
import org.dromara.heron.domain.vo.ArticleWorkVo;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.dromara.heron.persistence.mapper.HeronArticleWorkMapper;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
import org.dromara.heron.api.IArticleWorkService;
import org.dromara.heron.api.contract.ToutiaoArticleContract;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;

/** 工作单行锁串行化新版本保存和审稿，视频工作单不参与锁定或写入。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleWorkServiceImpl implements IArticleWorkService {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_DRAFT_BYTES = 64 * 1024;
    private static final String PENDING = "pending";
    private final HeronNewsCandidateMapper candidates;
    private final HeronArticleWorkMapper works;
    private final HeronArticleVersionMapper versions;
    private final HeronAccessService access;

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public ArticleWorkVo create(long candidateId) {
        access.requirePermission("heron:articleWork:add");
        access.requirePermission("heron:articleWork:query");
        long actor = access.requireActor();
        HeronArticleWork existing = works.findByCandidateId(candidateId);
        if (existing != null) {
            return works.selectVoById(requireOwned(existing).getId());
        }
        var candidate = candidates.selectById(candidateId);
        if (candidate == null) {
            throw new HeronAccessException();
        }
        if (candidate.getSourceKind() != null && !candidate.getSourceKind().isBlank()) {
            throw new HeronBusinessException(409, "article_candidate_ineligible", "选题闸：图文工作单只接采集或手录的热点候选");
        }
        var work = new HeronArticleWork();
        work.setId(IdUtil.getSnowflakeNextId());
        work.setCandidateId(candidateId);
        work.setOwnerId(actor);
        work.setCandidateTitle(candidate.getTitle());
        work.setEvidenceSnapshot(candidate.getEvidence());
        work.setCreateBy(actor);
        work.setUpdateBy(actor);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        work.setCreateTime(now);
        work.setUpdateTime(now);
        try {
            if (works.insert(work) != 1) {
                throw conflict("article_work_conflict", "工作单未能保存，请重新查询候选的图文工作单");
            }
        } catch (DuplicateKeyException e) {
            // READ_COMMITTED 重新读取唯一键竞争中的胜者，不能把他人的工作单回给当前用户。
            existing = works.findByCandidateId(candidateId);
            if (existing == null) throw e;
            return works.selectVoById(requireOwned(existing).getId());
        }
        log.info("图文工作单已创建 candidateId={} workId={}", candidateId, work.getId());
        return works.selectVoById(work.getId());
    }

    @Override
    public ArticleWorkVo get(long workId) {
        access.requirePermission("heron:articleWork:query");
        requireOwned(works.selectById(workId));
        return works.selectVoById(workId);
    }

    @Override
    public PageResult<ArticleVersionVo> history(long workId, PageQuery pageQuery) {
        access.requirePermission("heron:articleWork:query");
        requireOwned(works.selectById(workId));
        var query = QueryBuilder.lambda(HeronArticleVersion.class).eq(HeronArticleVersion::getWorkId, workId)
            .orderByDesc(HeronArticleVersion::getVersionNo).build();
        query.select(HeronArticleVersion.class, field -> !"contentSnapshot".equals(field.getProperty()));
        var page = versions.selectVoPage(pageQuery.build(), query);
        return PageResult.build(page.getRecords(), page.getTotal());
    }

    @Override
    public ArticleVersionVo version(long workId, long versionId) {
        access.requirePermission("heron:articleWork:query");
        requireOwned(works.selectById(workId));
        var version = versions.selectVoById(versionId);
        if (version == null || !Objects.equals(version.getWorkId(), workId)) {
            throw new HeronAccessException();
        }
        return version;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ArticleVersionVo saveVersion(long workId, ArticleVersionBo bo) {
        access.requirePermission("heron:articleWork:edit");
        var work = requireOwned(works.lockById(workId));
        if (bo == null || bo.article() == null || !bo.article().isObject()) {
            throw new HeronBusinessException(400, "article_draft_invalid", "稿件草稿必须是 JSON 对象");
        }
        requireLatest(work, bo.expectedLatestVersionId());
        String snapshot = bo.article().toString();
        byte[] bytes = snapshot.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_DRAFT_BYTES) {
            throw new HeronBusinessException(413, "article_draft_too_large", "稿件草稿不得超过 64 KiB");
        }
        int versionNo = work.getLatestVersionId() == null ? 1 : requireVersion(workId, work.getLatestVersionId()).getVersionNo() + 1;
        long actor = access.requireActor();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        var version = new HeronArticleVersion();
        version.setId(IdUtil.getSnowflakeNextId());
        version.setWorkId(workId);
        version.setVersionNo(versionNo);
        version.setContentSnapshot(snapshot);
        version.setContentSha256(DigestUtil.sha256Hex(bytes));
        version.setAuthorIdentity("user:" + actor);
        version.setReviewStatus(PENDING);
        version.setCreateBy(actor);
        version.setUpdateBy(actor);
        version.setCreateTime(now);
        version.setUpdateTime(now);
        var update = new HeronArticleWork();
        update.setId(workId);
        update.setLatestVersionId(version.getId());
        update.setUpdateBy(actor);
        update.setUpdateTime(now);
        if (versions.insert(version) != 1 || works.updateById(update) != 1) {
            throw conflict("article_version_conflict", "稿件版本未能保存，请刷新工作单");
        }
        log.info("图文稿件已保存 workId={} versionId={} versionNo={}", workId, version.getId(), versionNo);
        return versions.selectVoById(version.getId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ArticleVersionVo importMarkdown(long workId, ArticleMarkdownBo bo) {
        access.requirePermission("heron:articleWork:edit");
        if (bo == null || bo.markdown() == null || bo.markdown().isBlank()) {
            throw new HeronBusinessException(400, "article_markdown_invalid", "Markdown 稿件不能为空");
        }
        var work = requireOwned(works.selectById(workId));
        ObjectNode article = ArticleMarkdown.parse(bo.markdown(), coverFallback(work, bo.coverAssetId()));
        return saveVersion(workId, new ArticleVersionBo(bo.expectedLatestVersionId(), article));
    }

    /** 中间稿不写封面：显式给了用给的，否则沿用上一版，没有历史版本时由解析器退回首张配图。 */
    private String coverFallback(HeronArticleWork work, String requested) {
        if (requested != null && !requested.isBlank()) {
            String explicit = requested.strip();
            if (!explicit.matches("[1-9][0-9]{0,18}")) {
                throw new HeronBusinessException(400, "article_markdown_invalid", "封面 ID 必须是正整数的十进制字符串");
            }
            return explicit;
        }
        if (work.getLatestVersionId() == null) return null;
        var latest = versions.selectById(work.getLatestVersionId());
        if (latest == null || latest.getContentSnapshot() == null) return null;
        JsonNode snapshot = JSON.readTree(latest.getContentSnapshot());
        String inherited = snapshot.path("cover_asset_id").asString("");
        return inherited.isBlank() ? null : inherited;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ArticleVersionVo review(long workId, long versionId, ArticleReviewBo bo) {
        access.requirePermission("heron:articleWork:review");
        var work = requireOwned(works.lockById(workId));
        var version = requireVersion(workId, versionId);
        requireLatest(work, versionId);
        String reason = bo == null || bo.reason() == null ? "" : bo.reason().strip();
        boolean approve = bo != null && "approved".equals(bo.decision());
        if (bo == null || (!approve && !"rejected".equals(bo.decision())) || reason.length() > 1000
            || reason.indexOf('\0') >= 0 || (!approve && reason.isEmpty())) {
            throw new HeronBusinessException(400, "article_review_invalid", "沙箱审稿结论或理由不合法；驳回必须填写理由");
        }
        String sha = version.getContentSha256();
        if (sha == null || !sha.equals(bo.contentSha256()) || !sha.equals(DigestUtil.sha256Hex(version.getContentSnapshot()))) {
            log.warn("图文审稿指纹不一致 workId={} versionId={}", workId, versionId);
            throw conflict("article_review_hash", "沙箱审稿闸：稿件指纹与该版本不一致，请重新查看版本");
        }
        String status = approve ? "sandbox_approved" : "sandbox_rejected";
        if (!PENDING.equals(version.getReviewStatus())) {
            if (status.equals(version.getReviewStatus()) && sha.equals(version.getReviewSha256())
                && reason.equals(Objects.toString(version.getReviewReason(), ""))) return versions.selectVoById(versionId);
            throw conflict("article_review_conflict", "当前版本已有沙箱审稿结论，修改请另存新版本");
        }
        if (approve) {
            var issues = ToutiaoArticleContract.violations(JSON.readTree(version.getContentSnapshot()));
            if (!issues.isEmpty()) {
                log.warn("图文成稿结构闸拒绝 workId={} versionId={} issueCount={}", workId, versionId, issues.size());
                throw conflict("article_contract_invalid", "成稿结构闸：" + String.join("；", issues.stream().limit(8).toList()));
            }
        }
        long actor = access.requireActor();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        var update = new HeronArticleVersion();
        update.setId(versionId);
        update.setReviewStatus(status);
        update.setReviewSha256(sha);
        update.setReviewBy(actor);
        update.setReviewAt(now);
        update.setReviewReason(reason.isEmpty() ? null : reason);
        update.setUpdateBy(actor);
        update.setUpdateTime(now);
        if (versions.updateById(update) != 1) {
            throw conflict("article_review_conflict", "沙箱审稿结论未能保存，请刷新版本");
        }
        log.info("图文沙箱审稿完成 workId={} versionId={} status={}", workId, versionId, status);
        return versions.selectVoById(versionId);
    }

    private HeronArticleWork requireOwned(HeronArticleWork work) {
        if (work == null || !access.isSelfOrAdmin(work.getOwnerId())) throw new HeronAccessException();
        return work;
    }

    private HeronArticleVersion requireVersion(long workId, long versionId) {
        var version = versions.selectById(versionId);
        if (version == null || !Objects.equals(version.getWorkId(), workId)) throw new HeronAccessException();
        return version;
    }

    private static void requireLatest(HeronArticleWork work, Long versionId) {
        if (!Objects.equals(work.getLatestVersionId(), versionId)) {
            throw conflict("article_version_conflict", "最新稿件版本已变化，请刷新后重试");
        }
    }

    private static HeronBusinessException conflict(String code, String message) {
        return new HeronBusinessException(409, code, message);
    }
}
