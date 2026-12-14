package org.dromara.heron.article.pipeline;

import org.dromara.heron.article.publish.ArticleSandboxPublisher;
import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.ArticleSandboxProperties;
import org.dromara.heron.article.workbench.ArticleArtifactService;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronArticleSandboxAttempt;
import org.dromara.heron.domain.HeronArticleSandboxBundle;
import org.dromara.heron.domain.HeronArticleWork;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.bo.ArticleSandboxSubmitBo;
import org.dromara.heron.domain.vo.ArticleSandboxAttemptVo;
import org.dromara.heron.domain.vo.ArticleVersionVo;
import org.dromara.heron.persistence.mapper.HeronArticleSandboxAttemptMapper;
import org.dromara.heron.persistence.mapper.HeronArticleSandboxBundleMapper;
import org.dromara.heron.persistence.mapper.HeronArticleWorkMapper;
import org.dromara.heron.api.IArticleWorkService;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 本地文章发布沙箱，无外部发布适配器、平台凭据或定时触发。 */
@Slf4j
@Service
@EnableConfigurationProperties(ArticleSandboxProperties.class)
public class ArticleSandboxService {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PERMISSION = "heron:articleWork:publishSandbox";
    private static final String STARTED = "started";
    private static final String UNKNOWN = "unknown";
    private static final String COMPLETED = "sandbox_completed";
    private static final String NOT_SUBMITTED = "not_submitted";
    private static final int RESOLUTION_WAIT_SECONDS = 120;
    private final IArticleWorkService articles;
    private final HeronArticleWorkMapper works;
    private final HeronArticleSandboxBundleMapper bundles;
    private final HeronArticleSandboxAttemptMapper attempts;
    private final HeronAccessService access;
    private final ArticleSandboxProperties policy;
    private final ArticleBundleService assembler;
    private final ArticleSandboxPublisher publisher;
    private final ArticleEvidenceStorage evidence;
    private final ArticleArtifactService artifacts;
    private final TransactionTemplate shortTx;

    public ArticleSandboxService(IArticleWorkService articles, HeronArticleWorkMapper works,
                                HeronArticleSandboxBundleMapper bundles, HeronArticleSandboxAttemptMapper attempts,
                                HeronAccessService access, ArticleSandboxProperties policy, ArticleBundleService assembler,
                                ArticleSandboxPublisher publisher, ArticleEvidenceStorage evidence,
                                ArticleArtifactService artifacts, PlatformTransactionManager manager) {
        this.articles = articles;
        this.works = works;
        this.bundles = bundles;
        this.attempts = attempts;
        this.access = access;
        this.policy = policy;
        this.assembler = assembler;
        this.publisher = publisher;
        this.evidence = evidence;
        this.artifacts = artifacts;
        this.shortTx = new TransactionTemplate(manager);
        shortTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        shortTx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 冻结服务端核验组装出的 ZIP，可按指纹下载预览。 */
    public FrozenBundle freeze(long workId, long versionId, Map<String, ArticleBundleService.Selection> picks) {
        requireEnabled();
        access.requirePermission(PERMISSION);
        var version = articles.version(workId, versionId);
        if (version.getProductionTaskId() != null) {
            throw conflict("article_sandbox_run_bundle_required", "Run 生成的版本只能登记原冻结包，请使用 /bundles/from-run");
        }
        var draft = JSON.readTree(version.getContentSnapshot());
        if (!version.getContentSha256().equals(DigestUtil.sha256Hex(draft.toString()))) {
            throw conflict("article_sandbox_bundle_hash", "冻结稿件指纹与储存内容不一致");
        }
        return register(workId, version, assembler.build(draft, picks));
    }

    /** 登记版本原始的 RENDER 字节，不重新搜图、下载素材或组包。 */
    public FrozenBundle freezeFromRun(long workId, long versionId) {
        requireEnabled();
        access.requirePermission(PERMISSION);
        var version = articles.version(workId, versionId);
        if (version.getProductionTaskId() == null) {
            throw conflict("article_sandbox_run_bundle_required", "该版本没有 Run 冻结包");
        }
        var render = artifacts.requireRunBundle(versionId, version.getProductionTaskId());
        byte[] zip = artifacts.read(render.getId());
        if (version.getContentSnapshot() == null || !Objects.equals(version.getContentSha256(),
            DigestUtil.sha256Hex(version.getContentSnapshot()))) {
            throw conflict("article_sandbox_bundle_hash", "冻结稿件指纹与储存内容不一致");
        }
        ArticleSandboxPublisher.validateArchive(zip, render.getSha256(), version.getContentSha256());
        return register(workId, version, zip);
    }

    private FrozenBundle register(long workId, ArticleVersionVo version, byte[] zip) {
        long versionId = version.getId();
        if (zip.length > ArticleSandboxPublisher.MAX_BUNDLE_BYTES) {
            throw new HeronBusinessException(413, "article_sandbox_bundle_large", "沙箱冻结包不能超过 8 MiB，请更换更小的图片");
        }
        String sha = DigestUtil.sha256Hex(zip);
        var existing = bundles.findDigest(versionId, sha);
        if (existing != null) return frozen(persist(existing));
        var bundle = new HeronArticleSandboxBundle();
        bundle.setId(IdUtil.getSnowflakeNextId());
        bundle.setWorkId(workId);
        bundle.setVersionId(versionId);
        bundle.setContentSha256(version.getContentSha256());
        bundle.setBundleSha256(sha);
        bundle.setArchive(zip);
        var now = now();
        bundle.setCreateTime(now);
        bundle.setUpdateTime(now);
        long actor = access.requireActor();
        bundle.setCreateBy(actor);
        bundle.setUpdateBy(actor);
        try {
            if (bundles.insert(bundle) != 1) throw conflict("article_sandbox_bundle_write", "冻结包未能保存");
        } catch (DuplicateKeyException e) {
            existing = bundles.findDigest(versionId, sha);
            if (existing == null) throw e;
            return frozen(persist(existing));
        }
        log.info("图文沙箱包已冻结 workId={} versionId={} bundleId={} bytes={}", workId, versionId, bundle.getId(), zip.length);
        return frozen(persist(bundle));
    }

    /** 把冻结包登记到对象存储；失败或未配置时保留库内副本，不阻断冻结。 */
    private HeronArticleSandboxBundle persist(HeronArticleSandboxBundle bundle) {
        if (bundle.getOssKey() != null && !bundle.getOssKey().isBlank()) return bundle;
        var stored = evidence.store(bundle.getWorkId(), bundle.getVersionId(), bundle.getContentSha256(),
            bundle.getBundleSha256(), bundle.getArchive());
        if (stored == null) return bundle;
        bundle.setOssKey(stored.key());
        bundle.setOssConfig(stored.configKey());
        var update = new HeronArticleSandboxBundle();
        update.setId(bundle.getId());
        update.setOssKey(stored.key());
        update.setOssConfig(stored.configKey());
        try {
            bundles.updateById(update);
        } catch (RuntimeException e) {
            log.warn("图文冻结包对象键回写失败 bundleId={} key={} reason={}", bundle.getId(), stored.key(), e.getMessage());
        }
        return bundle;
    }

    /** 库内副本优先；被清理后按对象键取回，指纹仍由调用方核对。 */
    private byte[] archive(HeronArticleSandboxBundle bundle) {
        byte[] local = bundle.getArchive();
        if (local != null && local.length > 0) return local;
        if (bundle.getOssKey() == null || bundle.getOssKey().isBlank() || bundle.getOssConfig() == null) {
            throw conflict("article_sandbox_bundle_missing", "发布沙箱闸：冻结包既无库内副本也无对象存储键");
        }
        return evidence.fetch(bundle.getOssConfig(), bundle.getOssKey());
    }

    /** 下载同一份冻结包，关闭沙箱后仍可查看既有证据。 */
    public byte[] download(long workId, long versionId, long bundleId) {
        access.requirePermission(PERMISSION);
        var version = articles.version(workId, versionId);
        var bundle = requireBundle(workId, versionId, bundleId);
        byte[] archive = archive(bundle);
        requireBundleHash(archive, bundle, bundle.getBundleSha256(), version.getContentSha256());
        return archive;
    }

    /** 确认沙箱提交。started 先提交事务，再运行本地校验；同槽重放只读原尝试。 */
    public ArticleSandboxAttemptVo submit(long workId, long versionId, ArticleSandboxSubmitBo input) {
        requireEnabled();
        access.requirePermission(PERMISSION);
        requireInput(input);
        var version = articles.version(workId, versionId);
        var existing = attempts.findSlot(input.account(), input.slotKey());
        if (existing != null) return replay(existing, workId, versionId, input);
        var bundle = requireBundle(workId, versionId, input.bundleId());
        if (version.getProductionTaskId() != null && !Objects.equals(bundle.getBundleSha256(),
            artifacts.requireRunBundle(versionId, version.getProductionTaskId()).getSha256())) {
            throw conflict("article_sandbox_run_bundle_required", "提交的包不是本 Run 冻结的 ZIP");
        }
        byte[] archive = archive(bundle);
        requireBundleHash(archive, bundle, input.bundleSha256(), version.getContentSha256());
        long actor = access.requireActor();
        HeronArticleSandboxAttempt attempt;
        try {
            attempt = shortTx.execute(tx -> begin(workId, versionId, input, actor, bundle.getContentSha256()));
        } catch (DuplicateKeyException e) {
            existing = attempts.findSlot(input.account(), input.slotKey());
            if (existing != null) return replay(existing, workId, versionId, input);
            throw conflict("article_sandbox_busy", "发布沙箱闸：账号有未决尝试，或该工作单已完成/锁定");
        }
        log.info("图文沙箱开始 workId={} versionId={} attemptId={} account={}", workId, versionId, attempt.getId(), input.account());
        try {
            var receipt = publisher.run(attempt, archive);
            if (!ArticleSandboxPublisher.receipt(attempt).equals(receipt)) {
                throw conflict("article_sandbox_receipt_invalid", "沙箱回执未匹配本次尝试");
            }
            if (!transition(attempt, COMPLETED, JSON.writeValueAsString(receipt), null, null, null)) {
                throw conflict("article_sandbox_transition", "沙箱尝试状态已经变化");
            }
        } catch (RuntimeException e) {
            String code = e instanceof HeronBusinessException business ? business.getCode() : "article_sandbox_result_unknown";
            log.warn("图文沙箱结果未确认 attemptId={} code={} error={}", attempt.getId(), code, e.getClass().getSimpleName());
            // 若完成事务已提交，不得把结果倒退为 unknown；若库不可写，started 本身已锁住重发。
            transition(attempt, UNKNOWN, null, code, null, null);
        }
        return attempts.selectVoById(attempt.getId());
    }

    /** 响应丢失时仍可按版本找到尝试 ID；关闭沙箱后也可查询。 */
    public PageResult<ArticleSandboxAttemptVo> history(long workId, long versionId, PageQuery pageQuery) {
        access.requirePermission(PERMISSION);
        articles.version(workId, versionId);
        var query = QueryBuilder.lambda(HeronArticleSandboxAttempt.class).eq(HeronArticleSandboxAttempt::getWorkId, workId)
            .eq(HeronArticleSandboxAttempt::getVersionId, versionId).orderByDesc(HeronArticleSandboxAttempt::getId).build();
        var page = attempts.selectVoPage(pageQuery.build(), query);
        return PageResult.build(page.getRecords(), page.getTotal());
    }

    /** 查询沙箱账本和回执，与平台发布事实无关。 */
    public ArticleSandboxAttemptVo attempt(long workId, long versionId, long attemptId) {
        access.requirePermission(PERMISSION);
        articles.version(workId, versionId);
        return attempts.selectVoById(requireAttempt(workId, versionId, attemptId).getId());
    }

    /** 人工确认执行已停止且没有回执后，释放账号和工作单；原槽位依然不可重发。 */
    public ArticleSandboxAttemptVo resolve(long workId, long versionId, long id, String sha, boolean stopped, String reason) {
        access.requirePermission(PERMISSION);
        articles.version(workId, versionId);
        var attempt = requireAttempt(workId, versionId, id);
        if (!attempt.getBundleSha256().equals(sha) || !stopped || reason == null || reason.isBlank()
            || reason.length() > 1000 || reason.indexOf('\0') >= 0) {
            throw new HeronBusinessException(400, "article_sandbox_resolution_invalid", "须核对包指纹、确认执行停止并填写核对理由");
        }
        if (NOT_SUBMITTED.equals(attempt.getStatus())) return attempts.selectVoById(id);
        if (!(STARTED.equals(attempt.getStatus()) || UNKNOWN.equals(attempt.getStatus())) || attempt.getReceiptJson() != null
            || now().isBefore(attempt.getCreateTime().plusSeconds(RESOLUTION_WAIT_SECONDS))) {
            throw conflict("article_sandbox_resolution_blocked", "仍可能在执行或已有结论，不得释放槽位保护");
        }
        if (!transition(attempt, NOT_SUBMITTED, null, null, access.requireActor(), reason.strip())) {
            throw conflict("article_sandbox_transition", "沙箱尝试状态已经变化");
        }
        return attempts.selectVoById(id);
    }

    private HeronArticleSandboxAttempt begin(long workId, long versionId, ArticleSandboxSubmitBo input, long actor, String contentSha) {
        HeronArticleWork work = works.lockById(workId);
        var version = articles.version(workId, versionId);
        if (work == null || !Objects.equals(work.getLatestVersionId(), versionId) || !"sandbox_approved".equals(version.getReviewStatus())
            || !contentSha.equals(version.getContentSha256()) || !contentSha.equals(version.getReviewSha256())) {
            throw conflict("article_sandbox_stale", "发布沙箱闸：仅允许提交已审核且指纹一致的最新稿件");
        }
        Set<Long> admitted = policy.getAccounts().get(input.account());
        String provenance = work.getEvidenceSnapshot();
        var evidence = (provenance == null || provenance.isBlank() ? JSON.createObjectNode() : JSON.readTree(provenance)).path("items");
        if (!policy.isEnabled() || admitted == null || !admitted.contains(input.sourceId()) || !evidence.isArray()
            || evidence.valueStream().noneMatch(item -> Long.toString(input.sourceId()).equals(item.path("sourceId").asString("")))) {
            throw conflict("article_sandbox_gray_denied", "账号灰度闸：目标账号未准入该来源，或来源不在冻结候选线索中");
        }
        var attempt = new HeronArticleSandboxAttempt();
        attempt.setId(IdUtil.getSnowflakeNextId());
        attempt.setWorkId(workId);
        attempt.setVersionId(versionId);
        attempt.setBundleId(input.bundleId());
        attempt.setContentSha256(contentSha);
        attempt.setBundleSha256(input.bundleSha256());
        attempt.setAccount(input.account());
        attempt.setSourceId(input.sourceId());
        attempt.setSlotKey(input.slotKey());
        attempt.setStatus(STARTED);
        var now = now();
        attempt.setCreateTime(now);
        attempt.setUpdateTime(now);
        attempt.setCreateBy(actor);
        attempt.setUpdateBy(actor);
        if (attempts.insert(attempt) != 1) throw conflict("article_sandbox_attempt_write", "未能登记尝试，不执行沙箱");
        return attempt;
    }

    private boolean transition(HeronArticleSandboxAttempt attempt, String status, String receipt, String failure, Long resolver, String reason) {
        var update = new HeronArticleSandboxAttempt();
        update.setStatus(status);
        update.setReceiptJson(receipt);
        update.setFailureCode(failure);
        update.setUpdateTime(now());
        update.setUpdateBy(resolver == null ? attempt.getCreateBy() : resolver);
        if (resolver != null) {
            update.setResolvedBy(resolver);
            update.setResolvedAt(update.getUpdateTime());
            update.setResolutionReason(reason);
        }
        var query = QueryBuilder.lambda(HeronArticleSandboxAttempt.class).eq(HeronArticleSandboxAttempt::getId, attempt.getId())
            .eq(HeronArticleSandboxAttempt::getStatus, attempt.getStatus()).build();
        return Boolean.TRUE.equals(shortTx.execute(tx -> attempts.update(update, query) == 1));
    }

    private ArticleSandboxAttemptVo replay(HeronArticleSandboxAttempt attempt, long workId, long versionId, ArticleSandboxSubmitBo input) {
        if (!Objects.equals(attempt.getWorkId(), workId) || !Objects.equals(attempt.getVersionId(), versionId)
            || !Objects.equals(attempt.getBundleId(), input.bundleId()) || !attempt.getBundleSha256().equals(input.bundleSha256())
            || !Objects.equals(attempt.getSourceId(), input.sourceId())) {
            throw conflict("article_sandbox_slot_conflict", "目标账号的该槽位已登记不同的提交内容");
        }
        return attempts.selectVoById(attempt.getId());
    }

    private HeronArticleSandboxAttempt requireAttempt(long workId, long versionId, long id) {
        var attempt = attempts.selectById(id);
        if (attempt == null || !Objects.equals(attempt.getWorkId(), workId) || !Objects.equals(attempt.getVersionId(), versionId)) throw new HeronAccessException();
        return attempt;
    }

    private HeronArticleSandboxBundle requireBundle(long workId, long versionId, long id) {
        var bundle = bundles.selectById(id);
        if (bundle == null || !Objects.equals(bundle.getWorkId(), workId) || !Objects.equals(bundle.getVersionId(), versionId)) throw new HeronAccessException();
        return bundle;
    }

    private static void requireBundleHash(byte[] archive, HeronArticleSandboxBundle bundle, String bundleSha, String contentSha) {
        if (archive == null || archive.length == 0 || archive.length > ArticleSandboxPublisher.MAX_BUNDLE_BYTES
            || !Objects.equals(bundle.getContentSha256(), contentSha) || !Objects.equals(bundle.getBundleSha256(), bundleSha)
            || !DigestUtil.sha256Hex(archive).equals(bundleSha)) {
            throw conflict("article_sandbox_bundle_hash", "发布沙箱闸：稿件或冻结包指纹不一致");
        }
    }

    private static void requireInput(ArticleSandboxSubmitBo input) {
        if (input == null || input.bundleId() == null || input.bundleId() <= 0 || input.sourceId() == null || input.sourceId() <= 0
            || !Objects.toString(input.bundleSha256(), "").matches("[0-9a-f]{64}")
            || !Objects.toString(input.account(), "").matches("[a-z][a-z0-9-]{0,63}")
            || !Objects.toString(input.slotKey(), "").matches("[a-z0-9][a-z0-9:_-]{0,79}")) {
            throw new HeronBusinessException(400, "article_sandbox_input", "冻结包、沙箱账号、来源或槽位标识不合法");
        }
    }

    private void requireEnabled() {
        if (!policy.isEnabled()) throw new HeronBusinessException(503, "article_sandbox_disabled", "图文发布沙箱未开启");
    }

    private static FrozenBundle frozen(HeronArticleSandboxBundle bundle) {
        return new FrozenBundle(bundle.getId(), bundle.getVersionId(), bundle.getContentSha256(), bundle.getBundleSha256());
    }

    private static LocalDateTime now() { return LocalDateTime.now(ZoneOffset.UTC); }

    private static HeronBusinessException conflict(String code, String reason) { return new HeronBusinessException(409, code, reason); }

    /** 只返回冻结包 ID 与绑定的两份指纹，ZIP 需另行下载。 */
    public record FrozenBundle(Long id, Long versionId, String contentSha256, String bundleSha256) { }
}
