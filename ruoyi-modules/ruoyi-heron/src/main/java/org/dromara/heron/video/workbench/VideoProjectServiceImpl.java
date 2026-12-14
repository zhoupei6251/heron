package org.dromara.heron.video.workbench;

import org.dromara.heron.video.director.ProfileRegistry;
import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.heron.domain.EditorialOverride;
import org.dromara.heron.domain.EditorialSelection;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronNewsCandidate;
import org.dromara.heron.domain.HeronNewsWork;
import org.dromara.heron.domain.HeronProductionContext;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronVideoProject;
import org.dromara.heron.domain.HeronVideoVersion;
import org.dromara.heron.domain.bo.ProductionSubmitBo;
import org.dromara.heron.domain.bo.VideoProjectBo;
import org.dromara.heron.domain.bo.VideoProjectQueryBo;
import org.dromara.heron.domain.bo.VideoProjectRunBo;
import org.dromara.heron.domain.vo.ProjectRunVo;
import org.dromara.heron.domain.vo.ProductionReceiptVo;
import org.dromara.heron.domain.vo.VideoProjectVo;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.enums.ProductionStatus;
import org.dromara.heron.domain.enums.RunKind;
import org.dromara.heron.domain.enums.VideoProjectOrigin;
import org.dromara.heron.domain.enums.VideoProjectStatus;
import org.dromara.heron.persistence.mapper.HeronNewsCandidateMapper;
import org.dromara.heron.persistence.mapper.HeronNewsWorkMapper;
import org.dromara.heron.persistence.mapper.HeronProductionContextMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronVideoProjectMapper;
import org.dromara.heron.persistence.mapper.HeronVideoVersionMapper;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.api.IProductionService;
import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.api.IVideoProjectService;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.dromara.heron.kernel.support.NewsDedup;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 视频项目生命周期与 Run 发起。
 *
 * <p>M1 阶段 Run 仍由现有生产任务账本承载，项目通过 {@code legacy_work_id} 桥接现有作品；
 * Run 状态在读取时对账回项目状态，M2 改由子任务 DAG 聚合器推送。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VideoProjectServiceImpl implements IVideoProjectService {

    private static final String PROJECT_CONFIG_EMPTY = "{}";
    private static final String LEGACY_GRAPH_VERSION = "m1-legacy";

    private final HeronVideoProjectMapper projects;
    private final HeronProductionTaskMapper tasks;
    private final HeronProductionContextMapper contexts;
    private final HeronVideoVersionMapper versions;
    private final HeronNewsWorkMapper works;
    private final HeronNewsCandidateMapper candidates;
    private final IProductionService production;
    private final IRunTaskService runTasks;
    private final HeronProductionProperties properties;
    private final HeronAccessService access;

    @Override
    public PageResult<VideoProjectVo> queryPageList(VideoProjectQueryBo bo, PageQuery pageQuery) {
        long actor = access.requireActor();
        boolean allScope = LoginHelper.isSuperAdmin(actor)
            || access.hasAllScope(ProductionBizType.vibe_video);
        Map<String, Object> params = bo.getParams();
        var wrapper = QueryBuilder.lambda(HeronVideoProject.class)
            .likeIfText(HeronVideoProject::getTitle, bo.getTitle())
            .eqIfText(HeronVideoProject::getStatus, bo.getStatus())
            .eqIfText(HeronVideoProject::getOriginType, bo.getOriginType())
            .eqIfPresent(HeronVideoProject::getOwnerId, allScope ? null : actor)
            .betweenParams(HeronVideoProject::getCreateTime, params, "beginCreateTime", "endCreateTime")
            .orderByDesc(HeronVideoProject::getUpdateTime)
            .build();
        var page = projects.selectVoPage(pageQuery.build(), wrapper);
        for (VideoProjectVo vo : page.getRecords()) {
            syncAndDecorate(vo);
        }
        return PageResult.build(page.getRecords(), page.getTotal());
    }

    @Override
    public VideoProjectVo queryById(long projectId) {
        HeronVideoProject project = projects.selectById(projectId);
        if (project == null) {
            throw new HeronAccessException();
        }
        access.requireObject(project.getOwnerId(), ProductionBizType.vibe_video, "heron:project:query");
        VideoProjectVo vo = MapstructUtils.convert(project, VideoProjectVo.class);
        syncAndDecorate(vo);
        return vo;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public VideoProjectVo insertByBo(VideoProjectBo bo) {
        long actor = access.requireActor();
        HeronVideoProject project = MapstructUtils.convert(bo, HeronVideoProject.class);
        project.setId(IdUtil.getSnowflakeNextId());
        project.setOwnerId(actor);
        project.setOriginType(originType(bo.getOriginType()));
        project.setStatus(VideoProjectStatus.draft.name());
        project.setProjectConfig(StringUtils.isBlank(bo.getProjectConfig())
            ? PROJECT_CONFIG_EMPTY : bo.getProjectConfig());
        project.setRevision(0L);
        if (projects.insert(project) != 1) {
            throw new HeronBusinessException(503, "project_insert_failed", "项目创建失败");
        }
        return MapstructUtils.convert(project, VideoProjectVo.class);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public VideoProjectVo updateByBo(VideoProjectBo bo) {
        if (bo == null || bo.getId() == null) {
            throw new HeronBusinessException(400, "project_id_missing", "修改项目必须提供主键");
        }
        HeronVideoProject existing = projects.selectById(bo.getId());
        if (existing == null) {
            throw new HeronAccessException();
        }
        access.requireObject(existing.getOwnerId(), ProductionBizType.vibe_video, "heron:project:edit");
        if (VideoProjectStatus.running.name().equals(existing.getStatus())) {
            throw new HeronBusinessException(409, "project_running", "项目正在生产，不能修改配置");
        }
        if (bo.getRevision() == null || !bo.getRevision().equals(existing.getRevision())) {
            throw new HeronBusinessException(409, "project_revision_conflict", "项目已被修改，请刷新后重试");
        }
        HeronVideoProject update = MapstructUtils.convert(bo, HeronVideoProject.class);
        update.setOriginType(originType(bo.getOriginType() == null ? existing.getOriginType() : bo.getOriginType()));
        update.setProjectConfig(StringUtils.isBlank(bo.getProjectConfig())
            ? existing.getProjectConfig() : bo.getProjectConfig());
        if (projects.updateById(update) != 1) {
            throw new HeronBusinessException(409, "project_revision_conflict", "项目已被修改，请刷新后重试");
        }
        return MapstructUtils.convert(projects.selectById(bo.getId()), VideoProjectVo.class);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProjectRunVo createRun(long projectId, VideoProjectRunBo bo) {
        HeronVideoProject project = projects.lockById(projectId);
        if (project == null) {
            throw new HeronAccessException();
        }
        access.requireObject(project.getOwnerId(), ProductionBizType.vibe_video, "heron:project:generate");
        if (VideoProjectStatus.archived.name().equals(project.getStatus())) {
            throw new HeronBusinessException(409, "project_archived", "已归档项目不能发起运行");
        }
        syncProjectRun(project);
        if (project.getActiveRunId() != null) {
            HeronProductionTask active = tasks.selectById(project.getActiveRunId());
            if (active != null && !isTerminal(active.getStatus())) {
                throw new HeronBusinessException(409, "project_run_inflight", "项目已有在途运行");
            }
        }

        long actor = access.requireActor();
        long workId = ensureWork(project, actor);
        HeronNewsWork work = works.selectById(workId);
        if (work == null) {
            throw new HeronBusinessException(409, "project_work_missing", "项目承载作品不存在");
        }
        String runKind = runKind(bo.getRunKind());
        String requestKey = StringUtils.isBlank(bo.getRequestKey())
            ? "project-run:" + projectId + ":" + IdUtil.fastSimpleUUID()
            : bo.getRequestKey();
        // 与作品页手工生成同闸：按当前版本冻结快照的 kind 选证据来源并沿用冻结策划结论；无快照时按文稿证据（article）提交。
        // creativeEngine 开启时由 admissionLane 转入 vibe_video 执行队列。
        HeronNewsCandidate candidate = work.getCandidateId() == null
            ? null : candidates.selectById(work.getCandidateId());
        HeronVideoVersion current = work.getCurrentVersionId() == null
            ? null : versions.selectById(work.getCurrentVersionId());
        JsonNode snapshot = current == null
            ? VideoWorkSupport.JSON.createObjectNode()
            : VideoWorkSupport.JSON.readTree(current.getInputSnapshot());
        ProductionBizType source = ProductionBizType.fromKind(snapshot.path("kind").asString(""));
        GenerationEntryGates.requireManualGenerate(snapshot, source, candidate);
        EditorialOverride override = GenerationEntryGates.frozenSelectionOverride(snapshot);
        ProductionReceiptVo receipt = production.submit(new ProductionSubmitBo(
            source, workId, requestKey, work.getRevision(), null, null, override));
        HeronProductionTask task = tasks.selectById(receipt.taskId());
        if (task == null) {
            throw new IllegalStateException("生产任务创建后不可见：" + receipt.taskId());
        }
        // 重复 requestKey：同一项目直接返回原 Run；已被别的项目占用则拒绝。
        if (task.getProjectId() != null) {
            if (projectId == task.getProjectId()) {
                return ProjectRunVo.from(task);
            }
            throw new HeronBusinessException(409, "project_run_key_conflict", "请求键已被其他项目使用");
        }

        int runNo = tasks.maxRunNo(projectId) + 1;
        task.setProjectId(projectId);
        task.setRunNo(runNo);
        task.setRunKind(runKind);
        task.setParentRunId(bo.getParentRunId());
        task.setGraphVersion(LEGACY_GRAPH_VERSION);
        HeronProductionContext context = contexts.selectOne(QueryBuilder.lambda(HeronProductionContext.class)
            .eq(HeronProductionContext::getTaskId, task.getId())
            .last("LIMIT 1")
            .build());
        if (context != null) {
            task.setContextId(context.getId());
        }
        tasks.updateById(task);
        if (context != null) {
            contexts.lambda()
                .set(HeronProductionContext::getProjectId, projectId)
                .set(HeronProductionContext::getUpdateTime, LocalDateTime.now())
                .eq(HeronProductionContext::getId, context.getId())
                .update();
        }
        var version = versions.selectById(receipt.versionId());
        if (version != null) {
            version.setProjectId(projectId);
            version.setContextId(context == null ? null : context.getId());
            versions.updateById(version);
        }

        projects.lambda()
            .set(HeronVideoProject::getActiveRunId, task.getId())
            .set(HeronVideoProject::getCurrentVersionId, receipt.versionId())
            .set(HeronVideoProject::getStatus, VideoProjectStatus.running.name())
            .set(HeronVideoProject::getUpdateTime, LocalDateTime.now())
            .eq(HeronVideoProject::getId, projectId)
            .update();
        log.info("项目发起运行 projectId={} runId={} runNo={} workId={}", projectId, task.getId(), runNo, workId);
        if (properties.isDagEnabled()) {
            runTasks.planPipelineTask(task);
        }
        return ProjectRunVo.from(task);
    }

    @Override
    public List<ProjectRunVo> queryRuns(long projectId) {
        HeronVideoProject project = projects.selectById(projectId);
        if (project == null) {
            throw new HeronAccessException();
        }
        access.requireObject(project.getOwnerId(), ProductionBizType.vibe_video, "heron:project:query");
        return tasks.selectByProject(projectId).stream().map(ProjectRunVo::from).toList();
    }

    /**
     * M1 桥接：项目要复用现有 pipeline，必须有一条现有作品承载候选、版本与活动任务。
     *
     * <p>shortcut: 手工/研究项目会补一条占位候选与作品，M2 引入 Project 原生 Domain 后删除。
     */
    private long ensureWork(HeronVideoProject project, long actor) {
        if (project.getLegacyWorkId() != null) {
            HeronNewsWork work = works.selectById(project.getLegacyWorkId());
            if (work == null) {
                throw new HeronBusinessException(409, "project_work_missing", "项目承载作品不存在");
            }
            return work.getId();
        }
        long candidateId;
        if (VideoProjectOrigin.candidate.name().equals(project.getOriginType())
            && project.getOriginRefId() != null) {
            HeronNewsCandidate candidate = candidates.selectById(project.getOriginRefId());
            if (candidate == null) {
                throw new HeronBusinessException(409, "project_candidate_missing", "来源候选不存在");
            }
            HeronNewsWork existing = works.byCandidate(candidate.getId());
            if (existing != null) {
                linkWork(project, existing.getId());
                return existing.getId();
            }
            candidateId = candidate.getId();
        } else {
            candidateId = createPlaceholderCandidate(project, actor);
        }
        HeronNewsWork work = new HeronNewsWork();
        work.setId(IdUtil.getSnowflakeNextId());
        work.setCandidateId(candidateId);
        work.setOwnerId(project.getOwnerId());
        work.setTitle(project.getTitle());
        work.setDraft(StringUtils.isBlank(project.getTopic()) ? project.getTitle() : project.getTopic());
        work.setRevision(1L);
        work.setNextVersion(1);
        work.setAutoPublish("1");
        work.setTemplateKey(EditorialSelection.LineStyle.EXPLAINER);
        work.setVoiceKey(ProfileRegistry.DEFAULT_VOICE);
        work.setCreateBy(actor);
        work.setUpdateBy(actor);
        work.setCreateTime(LocalDateTime.now());
        work.setUpdateTime(LocalDateTime.now());
        if (works.insert(work) != 1) {
            throw new HeronBusinessException(503, "project_work_insert_failed", "项目承载作品创建失败");
        }
        linkWork(project, work.getId());
        return work.getId();
    }

    /** 项目原生主题没有候选，建一条不进热榜池的占位候选承载证据链。 */
    private long createPlaceholderCandidate(HeronVideoProject project, long actor) {
        HeronNewsCandidate candidate = new HeronNewsCandidate();
        candidate.setId(IdUtil.getSnowflakeNextId());
        candidate.setTitle(project.getTitle());
        candidate.setSummary(StringUtils.isBlank(project.getTopic()) ? project.getTitle() : project.getTopic());
        candidate.setDedupKey(DigestUtil.sha256Hex("video-project:" + project.getId()));
        candidate.setNormalizedTitle(NewsDedup.normalizedTitle(project.getTitle()));
        candidate.setSourceKind(VideoProjectOrigin.manual.name());
        candidate.setEvidence(JsonUtils.toJsonString(Map.of("items", List.of(), "evidenceTruncated", false)));
        candidate.setHitCount(1L);
        candidate.setHeatScore(0L);
        candidate.setFirstSeenAt(LocalDateTime.now());
        candidate.setLastSeenAt(LocalDateTime.now());
        candidate.setCreateBy(actor);
        candidate.setUpdateBy(actor);
        candidate.setCreateTime(LocalDateTime.now());
        candidate.setUpdateTime(LocalDateTime.now());
        if (candidates.insert(candidate) != 1) {
            throw new HeronBusinessException(503, "project_candidate_insert_failed", "项目占位候选创建失败");
        }
        return candidate.getId();
    }

    private void linkWork(HeronVideoProject project, long workId) {
        projects.lambda()
            .set(HeronVideoProject::getLegacyWorkId, workId)
            .set(HeronVideoProject::getUpdateTime, LocalDateTime.now())
            .eq(HeronVideoProject::getId, project.getId())
            .update();
        project.setLegacyWorkId(workId);
    }

    /** M1 状态对账：活动 Run 终结后回写项目状态并释放活动位。 */
    private void syncProjectRun(HeronVideoProject project) {
        if (project.getActiveRunId() == null) {
            return;
        }
        HeronProductionTask run = tasks.selectById(project.getActiveRunId());
        if (run == null) {
            return;
        }
        if (associationBroken(project.getId(), run)) {
            // 半关联：活动位指向归属别的项目的 Run，先清掉活动位，不拿它派生项目状态。
            projects.lambda()
                .set(HeronVideoProject::getActiveRunId, null)
                .set(HeronVideoProject::getUpdateTime, LocalDateTime.now())
                .eq(HeronVideoProject::getId, project.getId())
                .update();
            project.setActiveRunId(null);
            log.warn("项目活动 Run 归属不一致，已清除半关联 projectId={} runId={} runProjectId={}",
                project.getId(), run.getId(), run.getProjectId());
            return;
        }
        String derived = derivedStatus(run.getStatus());
        if (derived == null) {
            return;
        }
        persistDerived(project.getId(), derived, run);
        if (isTerminal(run.getStatus())) {
            project.setActiveRunId(null);
            if (ProductionStatus.succeeded.name().equals(run.getStatus())) {
                project.setCurrentVersionId(run.getVersionId());
            }
        }
        project.setStatus(derived);
    }

    /** 列表/详情读取时派生活动 Run 状态；只在与库中不一致时回写。 */
    private void syncAndDecorate(VideoProjectVo vo) {
        if (vo.getActiveRunId() == null) {
            return;
        }
        HeronProductionTask run = tasks.selectById(vo.getActiveRunId());
        if (run == null) {
            return;
        }
        if (associationBroken(vo.getId(), run)) {
            vo.setActiveRunId(null);
            return;
        }
        vo.setActiveRunStatus(run.getStatus());
        vo.setActiveRunStage(run.getStage());
        vo.setActiveRunProgress(run.getProgress());
        String derived = derivedStatus(run.getStatus());
        if (derived == null) {
            return;
        }
        if (!derived.equals(vo.getStatus()) || isTerminal(run.getStatus())) {
            persistDerived(vo.getId(), derived, run);
        }
        vo.setStatus(derived);
        if (isTerminal(run.getStatus())) {
            vo.setActiveRunId(null);
            vo.setActiveRunStatus(run.getStatus());
            vo.setActiveRunStage(run.getStage());
            vo.setActiveRunProgress(run.getProgress());
        }
    }

    private void persistDerived(long projectId, String derived, HeronProductionTask run) {
        var chain = projects.lambda()
            .set(HeronVideoProject::getStatus, derived)
            .set(HeronVideoProject::getUpdateTime, LocalDateTime.now())
            .eq(HeronVideoProject::getId, projectId);
        if (isTerminal(run.getStatus())) {
            chain.set(HeronVideoProject::getActiveRunId, null);
            if (ProductionStatus.succeeded.name().equals(run.getStatus())) {
                chain.set(HeronVideoProject::getCurrentVersionId, run.getVersionId());
            }
        } else {
            chain.set(HeronVideoProject::getActiveRunId, run.getId());
        }
        chain.update();
    }

    /** 项目活动位与 Run.projectId 双向一致；Run 归属别的项目即视为半关联。 */
    private boolean associationBroken(long projectId, HeronProductionTask run) {
        return run.getProjectId() != null && !Long.valueOf(projectId).equals(run.getProjectId());
    }

    private String derivedStatus(String runStatus) {
        if (runStatus == null) {
            return null;
        }
        return VideoProjectStatus.fromRunStatus(ProductionStatus.valueOf(runStatus)).name();
    }

    private boolean isTerminal(String runStatus) {
        return ProductionStatus.succeeded.name().equals(runStatus)
            || ProductionStatus.failed.name().equals(runStatus)
            || ProductionStatus.cancelled.name().equals(runStatus);
    }

    private String originType(String value) {
        if (StringUtils.isBlank(value)) {
            return VideoProjectOrigin.manual.name();
        }
        try {
            return VideoProjectOrigin.valueOf(value).name();
        } catch (IllegalArgumentException e) {
            throw new HeronBusinessException(400, "project_origin_invalid", "项目来源非法：" + value);
        }
    }

    private String runKind(String value) {
        if (StringUtils.isBlank(value)) {
            return RunKind.initial.name();
        }
        try {
            return RunKind.valueOf(value).name();
        } catch (IllegalArgumentException e) {
            throw new HeronBusinessException(400, "project_run_kind_invalid", "运行类型非法：" + value);
        }
    }
}
