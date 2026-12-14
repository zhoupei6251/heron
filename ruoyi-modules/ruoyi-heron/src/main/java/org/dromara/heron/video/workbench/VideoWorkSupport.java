package org.dromara.heron.video.workbench;

import org.dromara.heron.video.pipeline.VideoProductionDomain;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.domain.*;
import org.dromara.heron.domain.vo.*;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.persistence.mapper.*;
import org.dromara.heron.distribution.publish.NewsPublishAttempts;
import org.dromara.heron.intake.research.OpportunityScore;
import org.dromara.heron.intake.research.PublishedTopicCatalog;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 作品与版本的共用取数、加锁、视图与入参校验；自 {@link VideoWorkServiceImpl} 原样拆出。
 *
 * <p>这些方法的调用方都已经在同一个事务里（门面的 {@code @Transactional} 或
 * {@code TransactionTemplate}），所以这里不加事务注解，也不引入新的代理层。
 */
final class VideoWorkSupport {
    /** 四条视频线共用一套权限；容量锁行也只认其中一行，具体是哪一条不影响语义。 */
    static final ProductionBizType LANE = ProductionBizType.news_explainer;
    /** 读冻结快照用本地 mapper：不引 Spring 上下文，快照形状是已冻结的 JSON，不需要多态类型。 */
    static final JsonMapper JSON = JsonMapper.builder().build();

    private final HeronNewsCandidateMapper candidateMapper;
    private final HeronNewsWorkMapper workMapper;
    private final HeronVideoVersionMapper versionMapper;
    private final HeronProductionLaneMapper laneMapper;
    private final HeronProductionTaskMapper taskMapper;
    private final HeronAccessService access;
    private final VideoProductionDomain domain;
    private final ProductionArtifactService artifacts;
    private final NewsPublishAttempts publishAttempts;
    private final ObjectProvider<Clock> clocks;
    private final HeronNewsProperties news;

    VideoWorkSupport(HeronNewsCandidateMapper candidateMapper, HeronNewsWorkMapper workMapper,
                     HeronVideoVersionMapper versionMapper, HeronProductionLaneMapper laneMapper,
                     HeronProductionTaskMapper taskMapper, HeronAccessService access, VideoProductionDomain domain,
                     ProductionArtifactService artifacts, NewsPublishAttempts publishAttempts,
                     ObjectProvider<Clock> clocks, HeronNewsProperties news) {
        this.candidateMapper = candidateMapper;
        this.workMapper = workMapper;
        this.versionMapper = versionMapper;
        this.laneMapper = laneMapper;
        this.taskMapper = taskMapper;
        this.access = access;
        this.domain = domain;
        this.artifacts = artifacts;
        this.publishAttempts = publishAttempts;
        this.clocks = clocks;
        this.news = news;
    }

    HeronVideoVersion lockVersion(long workId, long versionId, String action) {
        HeronNewsWork work = requireWork(workId, action);
        requireVersion(work, versionId);
        return lockMaintenanceVersion(workId, versionId);
    }

    /** 后台线程没有会话：直接按 id 取工作与版本并加锁，不走对象级权限校验。 */
    HeronVideoVersion lockVersionAny(long workId, long versionId) {
        HeronNewsWork work = workMapper.selectById(workId);
        if (work == null) throw new HeronAccessException();
        requireVersion(work, versionId);
        return lockMaintenanceVersion(workId, versionId);
    }

    HeronVideoVersion lockMaintenanceVersion(long workId, long versionId) {
        lockLane();
        domain.lockObject(workId);
        HeronVideoVersion snapshot = versionMapper.selectById(versionId);
        if (snapshot == null || snapshot.getWorkId() != workId) throw new HeronAccessException();
        HeronProductionTask task = taskMapper.lockById(snapshot.getTaskId());
        HeronVideoVersion version = versionMapper.lockById(versionId);
        domain.requireTask(version, task);
        return version;
    }

    HeronNewsWork requireWork(long id, String action) {
        HeronNewsWork work = workMapper.selectById(id);
        if (work == null) throw new HeronAccessException();
        access.requireObject(work.getOwnerId(), LANE, "heron:newsWork:" + action);
        return work;
    }

    HeronVideoVersion requireVersion(HeronNewsWork work, long id) {
        HeronVideoVersion version = versionMapper.selectById(id);
        if (version == null || !Objects.equals(version.getWorkId(), work.getId())
            || !Objects.equals(version.getOwnerId(), work.getOwnerId())) throw new HeronAccessException();
        domain.requireTask(version, taskMapper.selectById(version.getTaskId()));
        return version;
    }

    List<ProductionArtifactVo> readyFiles(HeronVideoVersion version) {
        if (version.getCleanedAt() != null || version.getCleanupStartedAt() != null) throw new HeronBusinessException(410, "news_files_expired", "文件已清理或正在清理");
        HeronProductionTask task = taskMapper.selectById(version.getTaskId());
        domain.requireTask(version, task);
        if (!"succeeded".equals(task.getStatus()) || version.getScript() == null || version.getDurationMs() == null || version.getDurationMs() <= 0) {
            throw conflict("not_complete", "生产任务尚未成功完成");
        }
        domain.validateChecks(version.getChecks(), version);
        List<ProductionArtifactVo> files = parseManifest(version);
        domain.validateManifest(version, task, files, false);
        for (ProductionArtifactVo file : files) {
            if (!artifacts.exists(file)) {
                throw new HeronBusinessException(410, "news_files_expired", "版本文件已不存在");
            }
        }
        domain.validateManifest(version, task, files, true);
        domain.verifyReports(files, version.getScript(), version.getChecks());
        return files;
    }

    NewsWorkVo workView(HeronNewsWork work) {
        NewsWorkVo vo = MapstructUtils.convert(work, NewsWorkVo.class);
        enrichWork(vo);
        return vo;
    }

    void enrichWork(NewsWorkVo vo) {
        if (vo.getCurrentVersionId() != null) {
            HeronVideoVersion version = versionMapper.selectById(vo.getCurrentVersionId());
            if (version == null || !Objects.equals(version.getWorkId(), vo.getId()) || !Objects.equals(version.getOwnerId(), vo.getOwnerId())) throw new HeronAccessException();
            vo.setCurrentVersion(versionView(version));
        }
        if (vo.getActiveTaskId() != null) {
            HeronProductionTask task = taskMapper.selectById(vo.getActiveTaskId());
            if (task == null || ProductionBizType.valueOf(task.getBizType()) == ProductionBizType.music_video
                || !Objects.equals(task.getBizId(), vo.getId())
                || !Objects.equals(task.getOwnerId(), vo.getOwnerId())) throw new HeronAccessException();
            vo.setActiveTask(MapstructUtils.convert(task, ProductionTaskVo.class));
        }
    }

    NewsVideoVersionVo versionView(HeronVideoVersion version) {
        HeronProductionTask task = taskMapper.selectById(version.getTaskId());
        domain.requireTask(version, task);
        NewsVideoVersionVo vo = MapstructUtils.convert(version, NewsVideoVersionVo.class);
        vo.setTaskStatus(task.getStatus());
        vo.setTaskErrorCode(task.getErrorCode());
        vo.setTaskErrorReason(task.getErrorReason());
        List<ProductionArtifactVo> files = parseManifest(version);
        if (!files.isEmpty()) domain.validateManifest(version, task, files, false);
        boolean retained = version.getCleanedAt() == null && version.getCleanupStartedAt() == null;
        vo.setArtifacts(files.stream().map(file -> {
            boolean available = retained;
            if (available) {
                try { domain.safePath(file); artifacts.verify(file); }
                catch (HeronBusinessException e) { available = false; }
            }
            return new ProductionFileVo(file.artifactId(), file.kind(), file.bytes(), file.sha256(), file.mediaType(), available);
        }).toList());
        return vo;
    }

    List<ProductionArtifactVo> parseManifest(HeronVideoVersion version) {
        try { return org.dromara.common.json.utils.JsonUtils.parseArray(version.getArtifactManifest(), ProductionArtifactVo.class); }
        catch (RuntimeException e) { throw conflict("manifest_invalid", "产物清单不合法"); }
    }

    NewsVideoVersionVo withPublishAttempt(NewsVideoVersionVo view) {
        withPublishAttempts(List.of(view));
        return view;
    }

    List<NewsVideoVersionVo> withPublishAttempts(List<NewsVideoVersionVo> views) {
        Map<Long, NewsPublishAttemptVo> attempts = publishAttempts.latest(views.stream().map(NewsVideoVersionVo::getId).toList());
        views.forEach(view -> view.setPublishAttempt(attempts.get(view.getId())));
        return views;
    }

    ProductionArtifactVo byKind(List<ProductionArtifactVo> files, String kind) {
        return files.stream().filter(a -> a != null && kind.equals(a.kind())).findFirst().orElseThrow(() -> conflict("manifest_incomplete", "产物清单不完整"));
    }

    ProductionArtifactVo byId(List<ProductionArtifactVo> files, String id) {
        return files.stream().filter(a -> a != null && Objects.equals(id, a.artifactId())).findFirst().orElseThrow(HeronAccessException::new);
    }

    void lockLane() { if (laneMapper.lockByType(LANE) == null) throw new HeronBusinessException(503, "news_lane_missing", "新闻生产线未初始化"); }

    /** 与已发布作品撞题则拒绝认领（可配置 pool-gate-enforced）。 */
    void assertTopicGate(HeronNewsCandidate candidate) {
        HeronNewsProperties.OpportunityScoring scoring = news.getOpportunityScoring();
        if (scoring != null && !scoring.isPoolGateEnforced()) {
            return;
        }
        String sourceType = HeronNewsCandidate.SOURCE_RESEARCH.equals(candidate.getSourceKind()) ? "research"
            : HeronNewsCandidate.SOURCE_KNOWLEDGE.equals(candidate.getSourceKind()) ? "knowledge" : "hot";
        List<String> blocklist = scoring == null || scoring.getBlocklist() == null ? List.of() : scoring.getBlocklist();
        var gate = PublishedTopicCatalog.gateCandidate(candidate, sourceType,
            PublishedTopicCatalog.load(versionMapper, workMapper, candidateMapper), blocklist, now());
        if (gate.gate() == OpportunityScore.Gate.BLOCK) {
            throw new HeronBusinessException(409, "duplicate_topic",
                gate.blockReason() == null ? "与已发布作品重复" : gate.blockReason());
        }
    }

    LocalDateTime now() { return LocalDateTime.now(clocks.getIfAvailable(Clock::systemUTC)); }

    static boolean sha(String value) { return value != null && value.matches("[0-9a-f]{64}"); }

    /** 只认 douyin.com 的 https 作品链接，拒绝任何可伪装成它的形状。 */
    static boolean douyinUrl(String value) {
        if (value == null || value.indexOf('\0') >= 0 || value.length() > 2048) return false;
        try {
            URI uri = new URI(value);
            String host = uri.getHost();
            return "https".equals(uri.getScheme()) && uri.getUserInfo() == null && uri.getPort() == -1
                && host != null && (host.equals("douyin.com") || host.endsWith(".douyin.com"))
                && uri.getPath() != null && uri.getPath().length() > 1;
        } catch (URISyntaxException e) {
            return false;
        }
    }

    static void text(String value, int max, String name) {
        if (value == null || value.isBlank() || value.length() > max || value.indexOf('\0') >= 0) throw invalid(name + "为空或超长");
    }

    static HeronBusinessException invalid(String message) { return new HeronBusinessException(400, "news_invalid_input", message); }

    static HeronBusinessException conflict(String code, String message) { return new HeronBusinessException(409, "news_" + code, message); }
}
