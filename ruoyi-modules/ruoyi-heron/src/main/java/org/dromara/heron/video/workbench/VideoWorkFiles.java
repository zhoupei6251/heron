package org.dromara.heron.video.workbench;

import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.*;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.*;


import org.dromara.heron.video.pipeline.VideoProductionDomain;
import org.dromara.heron.video.quality.QualityFrameService;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
import org.dromara.heron.persistence.mapper.HeronNewsWorkMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronVideoVersionMapper;
import org.dromara.heron.distribution.publish.NewsPublishAttempts;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.dromara.heron.video.workbench.VideoWorkSupport.conflict;
import static org.dromara.heron.video.workbench.VideoWorkSupport.invalid;

/** 文件预览/下载与过期清理：自 {@link VideoWorkServiceImpl} 原样拆出。 */
@Slf4j
final class VideoWorkFiles {
    private static final int RETENTION_DAYS = 15;

    private final HeronNewsCandidateMapper candidateMapper;
    private final HeronNewsWorkMapper workMapper;
    private final HeronVideoVersionMapper versionMapper;
    private final HeronProductionTaskMapper taskMapper;
    private final VideoProductionDomain domain;
    private final ProductionArtifactService artifacts;
    private final NewsPublishAttempts publishAttempts;
    private final QualityFrameService frameExtractor;
    private final PlatformTransactionManager transactionManager;
    private final VideoWorkSupport support;

    VideoWorkFiles(HeronNewsCandidateMapper candidateMapper, HeronNewsWorkMapper workMapper,
                   HeronVideoVersionMapper versionMapper, HeronProductionTaskMapper taskMapper,
                   VideoProductionDomain domain, ProductionArtifactService artifacts, NewsPublishAttempts publishAttempts,
                   QualityFrameService frameExtractor, PlatformTransactionManager transactionManager,
                   VideoWorkSupport support) {
        this.candidateMapper = candidateMapper;
        this.workMapper = workMapper;
        this.versionMapper = versionMapper;
        this.taskMapper = taskMapper;
        this.domain = domain;
        this.artifacts = artifacts;
        this.publishAttempts = publishAttempts;
        this.frameExtractor = frameExtractor;
        this.transactionManager = transactionManager;
        this.support = support;
    }

    VideoFileVo preview(long workId, long versionId, String artifactId) {
        HeronVideoVersion version = support.lockVersion(workId, versionId, "reviewPreview");
        ProductionArtifactVo selected = support.byId(support.parseManifest(version), artifactId);
        VideoProductionDomain.requirePreviewKind(selected.kind());
        support.readyFiles(version);
        return domain.openFile(version, selected);
    }

    /**
     * 补充评审抽帧：只读，不加锁也不落库。
     *
     * <p>帧是给人的画面证据，不改写质量报告，也不影响任何闸。
     */
    List<QualityFrameVo> qualityFrames(long workId, long versionId) {
        HeronVideoVersion version = support.requireVersion(support.requireWork(workId, "review"), versionId);
        if (version.getArtifactManifest() == null) throw new HeronBusinessException(410, "news_files_expired", "该版本还没有成片");
        support.readyFiles(version);
        return frameExtractor.extract(version);
    }

    VideoFileVo download(long workId, long versionId, String artifactId, String videoSha256) {
        HeronVideoVersion version = support.lockVersion(workId, versionId, "download");
        ProductionArtifactVo selected = support.byId(support.parseManifest(version), artifactId);
        if (!"mp4".equals(selected.kind())) throw new HeronAccessException();
        List<ProductionArtifactVo> files = support.readyFiles(version);
        if (!"approved".equals(version.getReviewStatus()) || !Objects.equals(selected.sha256(), videoSha256)
            || !Objects.equals(version.getReviewVideoSha(), selected.sha256())
            || !Objects.equals(version.getReviewContactSha(), support.byKind(files, "contact_sheet").sha256())) throw conflict("download_unapproved", "需审核通过且两个指纹仍匹配");
        return domain.openFile(version, selected);
    }

    /** 仅内部显式调用；无默认调度、无 HTTP 删除接口。每项失败返回安全原因，审核事实不变。 */
    List<VideoCleanupVo> cleanupExpired(boolean dryRun) {
        List<HeronVideoVersion> candidates = versionMapper.selectList(QueryBuilder.lambda(HeronVideoVersion.class)
            .le(HeronVideoVersion::getCreateTime, support.now().minusDays(RETENTION_DAYS)).isNull(HeronVideoVersion::getCleanedAt)
            .isNotNull(HeronVideoVersion::getArtifactManifest).orderByAsc(HeronVideoVersion::getId).build());
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        List<VideoCleanupVo> result = new ArrayList<>();
        for (HeronVideoVersion candidate : candidates) {
            try {
                Boolean eligible = tx.execute(status -> {
                    HeronVideoVersion version = support.lockMaintenanceVersion(candidate.getWorkId(), candidate.getId());
                    if (!cleanupEligible(version)) return false;
                    if (!dryRun && version.getCleanupStartedAt() == null) {
                        if (versionMapper.lambda().set(HeronVideoVersion::getCleanupStartedAt, support.now())
                            .set(HeronVideoVersion::getUpdateTime, support.now()).eq(HeronVideoVersion::getId, version.getId())
                            .isNull(HeronVideoVersion::getCleanupStartedAt).isNull(HeronVideoVersion::getCleanedAt).updateCount() != 1) {
                            throw conflict("cleanup_conflict", "清理状态已变化");
                        }
                    }
                    return true;
                });
                if (!Boolean.TRUE.equals(eligible)) continue;
                if (dryRun) { result.add(new VideoCleanupVo(candidate.getId(), false, null)); continue; }
                Boolean cleaned = tx.execute(status -> {
                    HeronVideoVersion version = support.lockMaintenanceVersion(candidate.getWorkId(), candidate.getId());
                    if (!cleanupEligible(version) || version.getCleanupStartedAt() == null) return false;
                    // Partial previous deletion is resumable; existing files must still pass the core verification.
                    for (ProductionArtifactVo file : support.parseManifest(version)) {
                        domain.safePath(file);
                        artifacts.cleanupFile(file);
                    }
                    if (versionMapper.lambda().set(HeronVideoVersion::getCleanedAt, support.now()).set(HeronVideoVersion::getUpdateTime, support.now())
                        .eq(HeronVideoVersion::getId, version.getId()).isNotNull(HeronVideoVersion::getCleanupStartedAt)
                        .isNull(HeronVideoVersion::getCleanedAt).updateCount() != 1) throw conflict("cleanup_conflict", "清理状态已变化");
                    return true;
                });
                result.add(new VideoCleanupVo(candidate.getId(), Boolean.TRUE.equals(cleaned), null));
            } catch (RuntimeException e) {
                String code = e instanceof HeronBusinessException business ? business.getCode() : "news_cleanup_failed";
                log.warn("News cleanup did not finish: versionId={}, code={}", candidate.getId(), code);
                result.add(new VideoCleanupVo(candidate.getId(), false, code));
            }
        }
        return List.copyOf(result);
    }

    private boolean cleanupEligible(HeronVideoVersion version) {
        if (version == null || version.getCleanedAt() != null || version.getCreateTime().isAfter(support.now().minusDays(RETENTION_DAYS))) return false;
        HeronNewsWork work = workMapper.selectById(version.getWorkId());
        HeronNewsCandidate candidate = candidateMapper.selectById(work.getCandidateId());
        if (work.getActiveTaskId() != null || candidate.getActiveTaskId() != null) return false;
        HeronNewsPublishAttempt publishing = publishAttempts.active(work.getCandidateId());
        if (publishing != null && !"published".equals(publishing.getStatus())) return false;
        if (taskMapper.selectCount(QueryBuilder.lambda(HeronProductionTask.class).in(HeronProductionTask::getBizType, ProductionBizType.videoLanes().stream().map(Enum::name).toList())
            .eq(HeronProductionTask::getBizId, work.getId()).in(HeronProductionTask::getStatus, List.of("queued", "running", "cancelling")).build()) > 0) return false;
        HeronProductionTask task = taskMapper.selectById(version.getTaskId());
        domain.validateManifest(version, task, support.parseManifest(version), false);
        return !domain.hasKeep(task, support.parseManifest(version));
    }
}
