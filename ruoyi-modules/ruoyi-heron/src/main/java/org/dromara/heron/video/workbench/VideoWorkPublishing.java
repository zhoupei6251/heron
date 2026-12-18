package org.dromara.heron.video.workbench;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.heron.config.properties.HeronPublishProperties;
import org.dromara.heron.domain.*;
import org.dromara.heron.domain.bo.VideoPublishBo;
import org.dromara.heron.domain.bo.VideoPublishResolveBo;
import org.dromara.heron.domain.bo.VideoPublishUrlBo;
import org.dromara.heron.domain.bo.VideoReviewBo;
import org.dromara.heron.domain.vo.VideoVersionVo;
import org.dromara.heron.domain.vo.ProductionArtifactVo;
import org.dromara.heron.api.IPublishAdapter;
import org.dromara.heron.video.pipeline.VideoProductionDomain;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
import org.dromara.heron.persistence.mapper.HeronNewsWorkMapper;
import org.dromara.heron.persistence.mapper.HeronVideoVersionMapper;
import org.dromara.heron.distribution.publish.DouyinCliPublishAdapter;
import org.dromara.heron.distribution.publish.NewsPublishAttempts;
import org.dromara.heron.distribution.publish.PublishInventorySync;
import org.dromara.heron.distribution.publish.SandboxPublishAdapter;
import org.dromara.heron.distribution.publish.YouTubePublishAdapter;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.dromara.heron.kernel.support.PublishGateChecks;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static org.dromara.heron.video.workbench.VideoWorkSupport.JSON;
import static org.dromara.heron.video.workbench.VideoWorkSupport.conflict;
import static org.dromara.heron.video.workbench.VideoWorkSupport.douyinUrl;
import static org.dromara.heron.video.workbench.VideoWorkSupport.invalid;
import static org.dromara.heron.video.workbench.VideoWorkSupport.sha;
import static org.dromara.heron.video.workbench.VideoWorkSupport.text;

/**
 * 发布回执、发布尝试裁决与确认前的准备：自 {@link VideoWorkServiceImpl} 原样拆出。
 *
 * <p>事务边界仍在门面：本类的方法只在门面的 {@code @Transactional} 或
 * {@code TransactionTemplate} 内部被调用，不自己开事务。
 */
@Slf4j
final class VideoWorkPublishing {
    private final HeronNewsCandidateMapper candidateMapper;
    private final HeronNewsWorkMapper workMapper;
    private final HeronVideoVersionMapper versionMapper;
    private final HeronAccessService access;
    private final VideoProductionDomain domain;
    private final PublishInventorySync inventorySync;
    private final org.dromara.heron.kernel.artifact.ProductionArtifactService artifacts;
    private final IPublishAdapter publishAdapter;
    private final HeronPublishProperties publish;
    private final NewsPublishAttempts publishAttempts;
    private final VideoWorkSupport support;
    private final VideoWorkVersions versions;

    VideoWorkPublishing(HeronNewsCandidateMapper candidateMapper, HeronNewsWorkMapper workMapper,
                        HeronVideoVersionMapper versionMapper, HeronAccessService access,
                        VideoProductionDomain domain, PublishInventorySync inventorySync,
                        org.dromara.heron.kernel.artifact.ProductionArtifactService artifacts,
                        IPublishAdapter publishAdapter, HeronPublishProperties publish,
                        NewsPublishAttempts publishAttempts, VideoWorkSupport support, VideoWorkVersions versions) {
        this.candidateMapper = candidateMapper;
        this.workMapper = workMapper;
        this.versionMapper = versionMapper;
        this.access = access;
        this.domain = domain;
        this.inventorySync = inventorySync;
        this.artifacts = artifacts;
        this.publishAdapter = publishAdapter;
        this.publish = publish;
        this.publishAttempts = publishAttempts;
        this.support = support;
        this.versions = versions;
    }

    VideoVersionVo publish(long workId, long versionId, VideoPublishBo bo) {
        validateManualReceipt(bo, publishAdapter.source());
        HeronVideoVersion version = support.lockVersion(workId, versionId, "publish");
        HeronNewsWork work = workMapper.selectById(workId);
        HeronNewsPublishAttempt active = publishAttempts.active(work.getCandidateId());
        if (active != null && !"published".equals(active.getStatus())) {
            throw conflict("publish_resolve_required", "请先核对当前发布尝试，不能另写回执绕过保护");
        }
        return support.withPublishAttempt(applyReceipt(workId, versionId, bo.workUrl(), bo.account(), bo.publishedAt(),
            bo.videoSha256(), publishAdapter.source(), access.requireActor(), false));
    }

    VideoVersionVo backfillPublishUrl(long workId, long versionId, VideoPublishUrlBo bo) {
        if (bo == null || !douyinUrl(bo.workUrl())) throw invalid("作品链接不合法");
        String url = bo.workUrl().strip();
        HeronVideoVersion version = support.lockVersion(workId, versionId, "publish");
        if (!DouyinCliPublishAdapter.SOURCE.equals(version.getPublishSource())) throw conflict("publish_source", "只有命令行发布的记录需要补链接");
        if (version.getPublishAt() == null) throw conflict("publish_not_submitted", "该版本尚未提交发布");
        if (version.getPublishUrl() != null) {
            if (version.getPublishUrl().equals(url)) return support.versionView(version);
            throw conflict("publish_conflict", "该版本已有作品链接");
        }
        if (versionMapper.lambda().set(HeronVideoVersion::getPublishUrl, url)
            .set(HeronVideoVersion::getUpdateBy, access.requireActor()).set(HeronVideoVersion::getUpdateTime, support.now())
            .eq(HeronVideoVersion::getId, versionId).isNull(HeronVideoVersion::getPublishUrl)
            .updateCount() != 1) throw conflict("publish_conflict", "作品链接已变化");
        return support.versionView(versionMapper.selectById(versionId));
    }

    /** 发布前的准备事务：先把审稿与尝试落盘，上传在事务之外。 */
    VideoWorkServiceImpl.PreparedPublish prepareConfirm(long workId, long versionId, VideoReviewBo bo, long actor, boolean system) {
        if (system) {
            HeronVideoVersion version = support.lockVersionAny(workId, versionId);
            if (VideoProductionDomain.humanReview(version)) {
                throw conflict("human_review_required", "人工审片版本必须由审片人批准，不能自动确认发布");
            }
            VideoWorkVersions.requireEditorialPass(version);
            VideoWorkServiceImpl.checkVisualPass(version.getQualityReport());
            List<ProductionArtifactVo> files = support.readyFiles(version);
            bo = new VideoReviewBo("approved", support.byKind(files, "contact_sheet").sha256(), support.byKind(files, "mp4").sha256(), null);
        }
        VideoVersionVo reviewed = versions.reviewAs(workId, versionId, bo, actor, system);
        if (bo == null || !"approved".equals(bo.decision())) {
            return new VideoWorkServiceImpl.PreparedPublish(reviewed, null, null);
        }
        HeronVideoVersion version = system ? support.lockVersionAny(workId, versionId) : support.lockVersion(workId, versionId, "publish");
        // 已发布就回放既有事实：重复点击不能因为沙箱回执时间变了而报冲突
        if (version.getPublishAt() != null) {
            return new VideoWorkServiceImpl.PreparedPublish(support.versionView(version), null, null);
        }
        HeronNewsWork work = workMapper.selectById(version.getWorkId());
        HeronNewsCandidate candidate = candidateMapper.selectById(work.getCandidateId());
        if (candidate == null) throw new HeronAccessException();
        if (candidate.getPublishedAt() != null) throw conflict("publish_conflict", "该候选已有发布记录，不能再次上传");
        HeronNewsPublishAttempt active = publishAttempts.active(work.getCandidateId());
        if (active != null) {
            if (Objects.equals(active.getVersionId(), versionId)) return new VideoWorkServiceImpl.PreparedPublish(reviewed, null, active.getId());
            throw conflict("publish_unknown", "该选题的另一版本已有发布尝试，请先核对结果");
        }
        List<ProductionArtifactVo> publishFiles = support.readyFiles(version);
        if (VideoProductionDomain.creativeVersion(version)) {
            var creative = domain.creativeDelivery(publishFiles);
            if (!creative.path("mediaPublishEligible").asBoolean(false)) {
                throw conflict("creative_media_not_cleared", "创意视频仅供试听：配乐或音效缺少可发布的授权记录");
            }
            if (VideoProductionDomain.humanReview(version)) {
                if (!"approved".equals(version.getReviewStatus())) {
                    throw conflict("human_review_required", "人工审片版本发布前必须由审片人批准");
                }
                PublishGateChecks.checkHumanReviewTechnical(version.getQualityReport());
            } else {
                VideoWorkServiceImpl.checkVisualPass(version.getQualityReport());
            }
        }
        Path file = artifacts.localPath(support.byKind(publishFiles, "mp4"));
        publishAdapter.validate();
        String account = publishAdapter.account();
        if (DouyinCliPublishAdapter.SOURCE.equals(publishAdapter.source()) && (account == null || account.isBlank())) {
            throw new HeronBusinessException(503, "publish_account_missing", "未配置目标发布账号");
        }
        HeronNewsPublishAttempt attempt = publishAttempts.begin(work.getCandidateId(), workId, versionId,
            version.getReviewVideoSha(), publishAdapter.source(), account, actor, support.now());
        String publishTitle = JsonUtils.getJsonMapper().readTree(version.getScript()).path("title").asString("");
        text(publishTitle, 200, "成片标题");
        PublishRequest request = new PublishRequest(version.getTaskId(), versionId,
            publishTitle, version.getReviewVideoSha(), support.now(),
            file, account, attributionDescription(publishFiles));
        return new VideoWorkServiceImpl.PreparedPublish(reviewed, request, attempt.getId());
    }

    /** CC_BY/CC_BY_SA 的署名随已校验 asset_manifest 进入发布描述；其他适配器保持原有描述语义。 */
    private String attributionDescription(List<ProductionArtifactVo> files) {
        ProductionArtifactVo manifest = files.stream().filter(file -> "asset_manifest".equals(file.kind()))
            .findFirst().orElse(null);
        if (manifest == null) {
            return "";
        }
        try (var input = artifacts.openVerified(manifest)) {
            byte[] bytes = input.readNBytes(256 * 1024 + 1);
            if (bytes.length > 256 * 1024 || bytes.length != manifest.bytes()
                || !DigestUtil.sha256Hex(bytes).equals(manifest.sha256())) {
                throw new HeronBusinessException(409, "publish_attribution_invalid", "素材署名清单指纹不匹配");
            }
            JsonNode selections = JSON.readTree(bytes).path("mediaSelections");
            List<String> credits = new ArrayList<>();
            for (JsonNode selection : selections) {
                if (MediaAssetLicensePolicy.requiresAttribution(selection.path("licenseCode").asString(""))) {
                    String credit = selection.path("attribution").asString("").strip();
                    if (credit.isEmpty()) {
                        throw new HeronBusinessException(409, "publish_attribution_missing", "发布素材缺少 CC 署名");
                    }
                    String source = selection.path("sourceUri").asString("").strip();
                    credits.add((credit + (source.isEmpty() ? "" : "（" + source + "）"))
                        + " / " + selection.path("licenseCode").asString(""));
                }
            }
            return credits.isEmpty() ? "" : "素材署名：\n" + String.join("\n", credits);
        } catch (IOException | RuntimeException e) {
            if (e instanceof HeronBusinessException business) {
                throw business;
            }
            throw new HeronBusinessException(409, "publish_attribution_invalid", "素材署名清单不可读", e);
        }
    }

    VideoVersionVo finishConfirm(long workId, long versionId, long attemptId, PublishReceipt receipt,
                                     long actor, boolean system) {
        HeronVideoVersion version = system ? support.lockVersionAny(workId, versionId) : support.lockVersion(workId, versionId, "publish");
        HeronNewsPublishAttempt attempt = publishAttempts.lock(attemptId);
        requireAttempt(version, attempt);
        if ("published".equals(attempt.getStatus()) && version.getPublishAt() != null) return support.versionView(version);
        if (!"started".equals(attempt.getStatus()) || receipt == null || !attempt.getSource().equals(receipt.source())) {
            throw conflict("publish_attempt_conflict", "发布尝试已处置或回执来源不匹配");
        }
        if (attempt.getAccount() != null && !attempt.getAccount().equals(receipt.account())) {
            throw conflict("publish_attempt_conflict", "回执账号与冻结的目标账号不一致");
        }
        if (DouyinCliPublishAdapter.SOURCE.equals(receipt.source())
            && (receipt.workUrl() == null || receipt.workUrl().isBlank())) {
            publishAttempts.finish(attempt, "submitted", receipt.account(), support.now());
            return support.versionView(version);
        }
        VideoVersionVo result = applyReceipt(workId, versionId, receipt.workUrl(), receipt.account(), receipt.publishedAt(),
            version.getReviewVideoSha(), receipt.source(), actor, system);
        publishAttempts.finish(attempt, "published", receipt.account(), support.now());
        return result;
    }

    VideoVersionVo resolvePublishAttempt(long workId, long versionId, long attemptId, VideoPublishResolveBo bo) {
        HeronVideoVersion version = support.lockVersion(workId, versionId, "publish");
        HeronNewsPublishAttempt attempt = publishAttempts.lock(attemptId);
        requireAttempt(version, attempt);
        if (bo == null || !Objects.equals(bo.videoSha256(), attempt.getVideoSha())
            || !Set.of("published", "not_published").contains(Objects.toString(bo.decision(), ""))) {
            throw invalid("核对结论必须匹配本次尝试的成片指纹");
        }
        long actor = access.requireActor();
        if ("published".equals(bo.decision())) {
            validateManualReceipt(bo.receipt(), attempt.getSource());
            if (!attempt.getVideoSha().equals(bo.receipt().videoSha256())) throw conflict("publish_hash", "核对回执与尝试指纹不一致");
            if (attempt.getAccount() != null && !attempt.getAccount().equals(bo.receipt().account().strip())) {
                throw conflict("publish_account", "核对账号与本次尝试的目标账号不一致");
            }
            if (!"published".equals(attempt.getStatus())) {
                NewsPublishAttempts.requireResolvable(attempt, "published", bo.reason(), bo.uploadStopped(),
                    publish.getTimeoutSeconds(), support.now());
            }
            VideoPublishBo receipt = bo.receipt();
            VideoVersionVo result = applyReceipt(workId, versionId, receipt.workUrl(), receipt.account(), receipt.publishedAt(),
                receipt.videoSha256(), attempt.getSource(), actor, false);
            if (!"published".equals(attempt.getStatus())) publishAttempts.resolve(attempt, "published", receipt.account(),
                actor, bo.reason(), bo.uploadStopped(), publish.getTimeoutSeconds(), support.now());
            return support.withPublishAttempt(result);
        }
        if ("not_published".equals(attempt.getStatus())) return support.withPublishAttempt(support.versionView(version));
        if (version.getPublishAt() != null) throw conflict("publish_conflict", "已有发布事实，不能解除保护");
        HeronNewsWork work = workMapper.selectById(workId);
        HeronNewsCandidate candidate = candidateMapper.selectById(work.getCandidateId());
        if (candidate == null || candidate.getPublishedAt() != null) throw conflict("publish_conflict", "选题已有发布事实，不能解除保护");
        publishAttempts.resolve(attempt, "not_published", null, actor, bo.reason(), bo.uploadStopped(),
            publish.getTimeoutSeconds(), support.now());
        return support.withPublishAttempt(support.versionView(version));
    }

    private void requireAttempt(HeronVideoVersion version, HeronNewsPublishAttempt attempt) {
        HeronNewsWork work = workMapper.selectById(version.getWorkId());
        if (!Objects.equals(attempt.getVersionId(), version.getId()) || !Objects.equals(attempt.getWorkId(), version.getWorkId())
            || work == null || !Objects.equals(attempt.getCandidateId(), work.getCandidateId())
            || !Objects.equals(attempt.getVideoSha(), version.getReviewVideoSha())) throw new HeronAccessException();
    }

    private void validateManualReceipt(VideoPublishBo bo, String source) {
        boolean validUrl = YouTubePublishAdapter.SOURCE.equals(source)
            ? YouTubePublishAdapter.youtubeUrl(bo == null ? null : bo.workUrl()) : douyinUrl(bo == null ? null : bo.workUrl());
        if (bo == null || bo.publishedAt() == null || !sha(bo.videoSha256()) || !validUrl) {
            throw invalid("作品链接、发布时间或成片指纹不合法");
        }
        text(bo.account(), 120, "账号标识");
    }

    /** 写发布事实。人工与沙箱只认各自的前缀，命令行出口如实留空链接——两边都不许冒充对方。 */
    private VideoVersionVo applyReceipt(long workId, long versionId, String workUrl, String account,
                                            LocalDateTime publishedAt, String videoSha256, String source,
                                            long actor, boolean system) {
        String url = workUrl == null || workUrl.isBlank() ? null : workUrl.strip();
        HeronVideoVersion version = system ? support.lockVersionAny(workId, versionId) : support.lockVersion(workId, versionId, "publish");
        boolean urlOk = switch (source) {
            case SandboxPublishAdapter.SOURCE -> url != null && url.startsWith(SandboxPublishAdapter.URL_PREFIX);
            // sau 不回传作品链接，回执只能空着；链接由人在后台复制后补
            case DouyinCliPublishAdapter.SOURCE -> url == null;
            case YouTubePublishAdapter.SOURCE -> YouTubePublishAdapter.youtubeUrl(url);
            default -> douyinUrl(url);
        };
        if (!urlOk || publishedAt == null || !sha(videoSha256)) throw invalid("作品链接、发布时间或成片指纹不合法");
        text(account, 120, "账号标识");
        // datetime(3) 只留毫秒；先截断，回执重放才能与已存事实逐位相等
        LocalDateTime published = publishedAt.truncatedTo(ChronoUnit.MILLIS);
        if (published.isAfter(support.now())) throw conflict("publish_time", "发布时间不能晚于当前时间");
        List<ProductionArtifactVo> files = support.readyFiles(version);
        ProductionArtifactVo video = support.byKind(files, "mp4"), contact = support.byKind(files, "contact_sheet");
        if (!"approved".equals(version.getReviewStatus())
            || !Objects.equals(version.getReviewVideoSha(), video.sha256())
            || !Objects.equals(version.getReviewContactSha(), contact.sha256())) throw conflict("publish_unapproved", "需审核通过且确认指纹仍与成片一致");
        if (!video.sha256().equals(videoSha256)) throw conflict("publish_hash", "回执指纹与该版本成片不一致");
        HeronNewsWork work = workMapper.selectById(version.getWorkId());
        HeronNewsCandidate candidate = candidateMapper.selectById(work.getCandidateId());
        if (candidate == null) throw new HeronAccessException();
        if (version.getPublishAt() != null) {
            if (Objects.equals(version.getPublishUrl(), url)
                && Objects.equals(version.getPublishAccount(), account.strip())
                && Objects.equals(version.getPublishAt(), published)
                && Objects.equals(version.getPublishVideoSha(), videoSha256)) return support.versionView(version);
            throw conflict("publish_conflict", "该版本已回填发布回执");
        }
        // 一个候选只有一条已发布事实；换版本重渲不能覆盖它，只能人工先处置
        if (candidate.getPublishedAt() != null) throw conflict("publish_conflict", "该候选已有发布记录");
        if (versionMapper.lambda().set(HeronVideoVersion::getPublishSource, source).set(HeronVideoVersion::getPublishUrl, url)
            .set(HeronVideoVersion::getPublishAccount, account.strip()).set(HeronVideoVersion::getPublishAt, published)
            .set(HeronVideoVersion::getPublishBy, actor).set(HeronVideoVersion::getPublishVideoSha, videoSha256)
            .set(HeronVideoVersion::getUpdateBy, actor).set(HeronVideoVersion::getUpdateTime, support.now())
            .eq(HeronVideoVersion::getId, versionId).eq(HeronVideoVersion::getReviewStatus, "approved")
            .isNull(HeronVideoVersion::getPublishAt).isNull(HeronVideoVersion::getCleanupStartedAt).updateCount() != 1) {
            throw conflict("publish_conflict", "发布回执已变化");
        }
        if (candidateMapper.lambda().set(HeronNewsCandidate::getPublishedAt, published)
            .set(HeronNewsCandidate::getUpdateBy, actor).set(HeronNewsCandidate::getUpdateTime, support.now())
            .eq(HeronNewsCandidate::getId, work.getCandidateId()).isNull(HeronNewsCandidate::getPublishedAt).updateCount() != 1) {
            throw conflict("publish_conflict", "候选发布状态已变化");
        }
        // 发布事实落库即同步库存：这一版从 RESERVED 翻 PUBLISHED，同作品其余可发布条目让位
        if (inventorySync != null) {
            inventorySync.onPublished(versionId);
        }
        return support.versionView(versionMapper.selectById(versionId));
    }
}
