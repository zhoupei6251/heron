package org.dromara.heron.video.workbench;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.*;
import org.dromara.heron.domain.vo.*;
import org.dromara.heron.video.pipeline.VideoProductionDomain;
import org.dromara.heron.persistence.mapper.HeronNewsWorkMapper;
import org.dromara.heron.persistence.mapper.HeronVideoVersionMapper;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.dromara.heron.kernel.support.PublishGateChecks;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

import static org.dromara.heron.video.workbench.VideoWorkSupport.JSON;
import static org.dromara.heron.video.workbench.VideoWorkSupport.LANE;

/** 版本列表、版本详情与审片/发布队列：自 {@link VideoWorkServiceImpl} 原样拆出。 */
@Slf4j
final class VideoWorkVersions {
    private final HeronNewsWorkMapper workMapper;
    private final HeronVideoVersionMapper versionMapper;
    private final HeronAccessService access;
    private final VideoProductionDomain domain;
    private final VideoWorkSupport support;

    VideoWorkVersions(HeronNewsWorkMapper workMapper, HeronVideoVersionMapper versionMapper,
                      HeronAccessService access, VideoProductionDomain domain, VideoWorkSupport support) {
        this.workMapper = workMapper;
        this.versionMapper = versionMapper;
        this.access = access;
        this.domain = domain;
        this.support = support;
    }

    PageResult<VideoVersionVo> versions(long workId, PageQuery pageQuery) {
        HeronNewsWork work = support.requireWork(workId, "query");
        Page<VideoVersionVo> page = versionMapper.selectVoPage(pageQuery.build(), QueryBuilder.lambda(HeronVideoVersion.class)
            .eq(HeronVideoVersion::getWorkId, workId).eq(HeronVideoVersion::getOwnerId, work.getOwnerId())
            .orderByDesc(HeronVideoVersion::getVersionNo).build());
        return PageResult.build(support.withPublishAttempts(page.getRecords().stream()
            .map(vo -> support.versionView(versionMapper.selectById(vo.getId()))).toList()), page.getTotal());
    }

    VideoVersionVo version(long workId, long versionId) {
        var version = support.requireVersion(support.requireWork(workId, "query"), versionId);
        var view = support.withPublishAttempt(support.versionView(version));
        if (VideoProductionDomain.creativeVersion(version) && view.getArtifacts().stream()
            .anyMatch(file -> "creative".equals(file.kind()) && file.available())) {
            JsonNode delivery = domain.creativeDelivery(support.parseManifest(version));
            var summary = JSON.createObjectNode();
            for (String key : List.of("schemaVersion", "status", "mediaPublishEligible", "plan", "scenes", "reviews", "finalReview")) {
                summary.set(key, delivery.path(key));
            }
            for (String key : List.of("reviewMode", "technicalReview")) {
                if (delivery.has(key)) {
                    summary.set(key, delivery.path(key));
                }
            }
            // 工作台看事实标识，不把原始摘录和 HTML 通过普通版本详情返回。
            var direction = (tools.jackson.databind.node.ObjectNode) summary.path("plan").path("direction").deepCopy();
            direction.remove("knowledge");
            ((tools.jackson.databind.node.ObjectNode) summary.path("plan")).set("direction", direction);
            view.setCreative(summary);
        }
        return view;
    }

    /**
     * 审片队列只按 review_status 过滤，不预先剔除渲染失败的版本：把它藏起来会让
     * 「生成了却没得审」变成看不见的问题。页面按 taskStatus 区分能不能审。
     */
    PageResult<VideoVersionVo> reviewQueue(PageQuery pageQuery) {
        access.requirePermission("heron:newsWork:review");
        Page<HeronVideoVersion> page = versionMapper.selectPage(pageQuery.build(), QueryBuilder.lambda(HeronVideoVersion.class)
            .eq(HeronVideoVersion::getReviewStatus, "pending")
            .eq(!access.hasAllScope(LANE), HeronVideoVersion::getOwnerId, access.requireActor())
            .orderByAsc(HeronVideoVersion::getCreateTime).build());
        List<VideoVersionVo> rows = titledViews(page.getRecords());
        return PageResult.build(support.withPublishAttempts(rows), page.getTotal());
    }

    /** 发布记录包含未决尝试；上传中、结果未知与平台已发布不能混作同一事实。 */
    PageResult<VideoVersionVo> published(PageQuery pageQuery) {
        access.requirePermission("heron:newsWork:list");
        var query = QueryBuilder.lambda(HeronVideoVersion.class)
            .eq(!access.hasAllScope(LANE), HeronVideoVersion::getOwnerId, access.requireActor())
            .orderByDesc(HeronVideoVersion::getUpdateTime).build();
        query.and(q -> q.isNotNull(HeronVideoVersion::getPublishAt).or().inSql(HeronVideoVersion::getId,
            "SELECT version_id FROM heron_news_publish_attempt WHERE status IN ('started','unknown','submitted')"));
        Page<HeronVideoVersion> page = versionMapper.selectPage(pageQuery.build(), query);
        return PageResult.build(support.withPublishAttempts(titledViews(page.getRecords())), page.getTotal());
    }

    private List<VideoVersionVo> titledViews(List<HeronVideoVersion> versions) {
        List<Long> workIds = versions.stream().map(HeronVideoVersion::getWorkId).distinct().toList();
        Map<Long, String> titles = workIds.isEmpty() ? Map.of() : workMapper.selectByIds(workIds).stream()
            .collect(java.util.stream.Collectors.toMap(HeronNewsWork::getId, HeronNewsWork::getTitle));
        return versions.stream().map(version -> {
            VideoVersionVo vo = listVersionView(version);
            vo.setWorkTitle(titles.get(version.getWorkId()));
            return vo;
        }).toList();
    }

    /**
     * 列表不能因为某一行读不到任务就整页 500：任务被清理或跨版本不一致时退回只有版本事实的视图。
     * 单条详情仍然走版本视图，让不一致在需要严格的地方暴露出来。
     */
    private VideoVersionVo listVersionView(HeronVideoVersion version) {
        VideoVersionVo vo;
        try {
            vo = support.versionView(version);
        } catch (RuntimeException e) {
            log.debug("版本 {} 的任务不可读，退回基础视图: {}", version.getId(), e.getMessage());
            vo = MapstructUtils.convert(version, VideoVersionVo.class);
        }
        // 列表不展示正文：一条 inputSnapshot 含整篇正文与证据，一页十行就是几百 KB，打开队列要等好几秒
        vo.setInputSnapshot(null);
        vo.setScript(null);
        return vo;
    }

    /** 审稿结论落库（不含发布）：自审核入口拆出，供发布前的准备阶段复用。 */
    VideoVersionVo reviewAs(long workId, long versionId, org.dromara.heron.domain.bo.VideoReviewBo bo, long actor, boolean system) {
        HeronVideoVersion version = system ? support.lockVersionAny(workId, versionId) : support.lockVersion(workId, versionId, "review");
        if (bo == null || !java.util.Set.of("approved", "rejected").contains(java.util.Objects.toString(bo.decision(), ""))
            || !VideoWorkSupport.sha(bo.contactSha256()) || !VideoWorkSupport.sha(bo.videoSha256()) || bo.reason() != null && bo.reason().length() > 1000
            || "rejected".equals(bo.decision()) && (bo.reason() == null || bo.reason().isBlank())) throw VideoWorkSupport.invalid("审核决议、双指纹或驳回理由不合法");
        List<ProductionArtifactVo> files = support.readyFiles(version);
        if (VideoProductionDomain.creativeVersion(version) && VideoProductionDomain.humanReview(version)) {
            // 人工审片前先验证冻结技术报告和双指纹所属版本都完整，再允许落批准/驳回决议。
            domain.creativeDelivery(files);
            PublishGateChecks.checkHumanReviewTechnical(version.getQualityReport());
        }
        ProductionArtifactVo video = support.byKind(files, "mp4"), contact = support.byKind(files, "contact_sheet");
        if (!video.sha256().equals(bo.videoSha256()) || !contact.sha256().equals(bo.contactSha256())) throw VideoWorkSupport.conflict("review_hash", "审核指纹与该版本不一致");
        if (!"pending".equals(version.getReviewStatus())) {
            if (version.getReviewStatus().equals(bo.decision()) && java.util.Objects.equals(version.getReviewContactSha(), bo.contactSha256())
                && java.util.Objects.equals(version.getReviewVideoSha(), bo.videoSha256())) return support.versionView(version);
            throw VideoWorkSupport.conflict("review_conflict", "已有审核决议：" + version.getReviewStatus());
        }
        if (versionMapper.lambda().set(HeronVideoVersion::getReviewStatus, bo.decision())
            .set(HeronVideoVersion::getReviewBy, actor).set(HeronVideoVersion::getReviewAt, support.now())
            .set(HeronVideoVersion::getReviewReason, bo.reason() == null ? null : bo.reason().strip())
            .set(HeronVideoVersion::getReviewContactSha, bo.contactSha256()).set(HeronVideoVersion::getReviewVideoSha, bo.videoSha256())
            .set(HeronVideoVersion::getUpdateBy, actor).set(HeronVideoVersion::getUpdateTime, support.now())
            .eq(HeronVideoVersion::getId, versionId).eq(HeronVideoVersion::getReviewStatus, "pending")
            .isNull(HeronVideoVersion::getReviewContactSha).isNull(HeronVideoVersion::getReviewVideoSha)
            .isNull(HeronVideoVersion::getCleanupStartedAt).updateCount() != 1) throw VideoWorkSupport.conflict("review_conflict", "审核状态已变化");
        return support.versionView(versionMapper.selectById(versionId));
    }

    static void requireEditorialPass(HeronVideoVersion version) {
        PublishGateChecks.checkEditorialPass(version.getEditorialReview());
    }
}
