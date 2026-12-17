package org.dromara.heron.kernel.execution;

import cn.hutool.core.util.IdUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronTaskStep;
import org.dromara.heron.domain.HeronUsageRecord;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.enums.ProductionStatus;
import org.dromara.heron.domain.bo.ProductionQueryBo;
import org.dromara.heron.domain.bo.ProductionSubmitBo;
import org.dromara.heron.domain.vo.ProductionArtifactVo;
import org.dromara.heron.domain.vo.ProductionFileVo;
import org.dromara.heron.domain.vo.ProductionReceiptVo;
import org.dromara.heron.domain.vo.ProductionReservationVo;
import org.dromara.heron.domain.vo.ProductionStepVo;
import org.dromara.heron.domain.vo.ProductionTaskVo;
import org.dromara.heron.domain.vo.ProductionUsageVo;
import org.dromara.heron.domain.vo.RunTaskVo;
import org.dromara.heron.persistence.mapper.HeronProductionLaneMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTaskStepMapper;
import org.dromara.heron.persistence.mapper.HeronUsageRecordMapper;
import org.dromara.heron.api.IProductionDomain;
import org.dromara.heron.api.IProductionService;
import org.dromara.heron.api.IRunTaskService;
import org.dromara.heron.kernel.observability.RunMetrics;
import org.dromara.heron.kernel.run.RunPlanRegistry;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.springframework.context.ApplicationContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/**
 * 生产请求的准入、幂等与取消。
 */
@lombok.extern.slf4j.Slf4j
@Service
public class ProductionServiceImpl implements IProductionService {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HeronProductionTaskMapper taskMapper;
    private final HeronProductionLaneMapper laneMapper;
    private final HeronTaskStepMapper stepMapper;
    private final HeronUsageRecordMapper usageMapper;
    private final ApplicationContext domains;
    private final HeronAccessService access;
    private final ProductionNotificationService notifications;
    private final org.dromara.heron.config.properties.HeronProductionProperties properties;
    private final RunMetrics metrics;

    /** Run 规划服务可选注入：旧测试构造器不传时为空；规划失败只告警，不阻断入队。 */
    @Autowired(required = false)
    private IRunTaskService runTasks;

    /** 规划注册表可选注入：审计「有规划器却无 run_task」；旧测试构造器不传时为空。 */
    @Autowired(required = false)
    private RunPlanRegistry planRegistry;

    /** 审计命中计数：有规划器但缺 run_task 的 Run 数，供测试与观测。 */
    private int planMissingSignals;

    public ProductionServiceImpl(HeronProductionTaskMapper taskMapper,
                                HeronProductionLaneMapper laneMapper,
                                HeronTaskStepMapper stepMapper,
                                HeronUsageRecordMapper usageMapper,
                                ApplicationContext domains,
                                HeronAccessService access,
                                ProductionNotificationService notifications,
                                org.dromara.heron.config.properties.HeronProductionProperties properties) {
        this(taskMapper, laneMapper, stepMapper, usageMapper, domains, access, notifications, properties,
            RunMetrics.noop());
    }

    @Autowired
    public ProductionServiceImpl(HeronProductionTaskMapper taskMapper,
                                 HeronProductionLaneMapper laneMapper,
                                 HeronTaskStepMapper stepMapper,
                                 HeronUsageRecordMapper usageMapper,
                                 ApplicationContext domains,
                                 HeronAccessService access,
                                 ProductionNotificationService notifications,
                                 org.dromara.heron.config.properties.HeronProductionProperties properties,
                                 RunMetrics metrics) {
        this.taskMapper = taskMapper;
        this.laneMapper = laneMapper;
        this.stepMapper = stepMapper;
        this.usageMapper = usageMapper;
        this.domains = domains;
        this.access = access;
        this.notifications = notifications;
        this.properties = properties;
        this.metrics = metrics == null ? RunMetrics.noop() : metrics;
    }

    /**
     * 入队后审计：登记了执行规划器的生产线却查不到 run_task 时，记 ERROR {@code pipeline_plan_missing}，
     * 仅作可观测信号，不阻断返回；无规划器的 legacy 线不参与该审计，缺 run_task 不算缺陷。
     */
    void auditPlanMissing(ProductionBizType type, long taskId) {
        if (runTasks == null || planRegistry == null || !planRegistry.supports(type)) {
            return;
        }
        try {
            List<RunTaskVo> tasks = runTasks.queryTasks(taskId);
            if (tasks == null || tasks.isEmpty()) {
                planMissingSignals++;
                log.error("pipeline_plan_missing taskId={} lane={} 有执行规划器但未生成 run_task", taskId, type);
            }
        } catch (RuntimeException e) {
            log.warn("pipeline_plan_missing 审计查询失败 taskId={} lane={} reason={}", taskId, type, e.toString());
        }
    }

    /** @return 本轮入队审计命中「有规划器却无 run_task」的次数 */
    int planMissingSignals() {
        return planMissingSignals;
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public ProductionReceiptVo submit(ProductionSubmitBo command) {
        validate(command);
        long actorId = access.requireActor();
        ProductionBizType type = command.bizType().admissionLane(properties.isCreativeEngineEnabled());
        String requestHash = requestHash(type, command);

        lockLane(type);
        HeronProductionTask existing = taskMapper.selectByRequest(actorId, type, command.bizId(), command.requestKey());
        if (existing == null && type != ProductionBizType.music_video) {
            var previousLane = type == ProductionBizType.vibe_video ? command.bizType() : ProductionBizType.vibe_video;
            existing = taskMapper.selectByRequest(actorId, previousLane, command.bizId(), command.requestKey());
        }
        if (existing != null) {
            var storedLane = ProductionBizType.valueOf(existing.getBizType());
            access.requireObject(existing.getOwnerId(), storedLane, HeronAccessService.generatePermission(storedLane));
            if (!existing.getRequestHash().equals(requestHash(storedLane, command))
                || storedLane == ProductionBizType.vibe_video && !command.bizType().kind()
                    .equals(JSON.readTree(existing.getInputSnapshot()).path("kind").asString(""))) {
                log.warn("生产请求键冲突 taskId={} lane={} bizId={} requestKey={}",
                    existing.getId(), storedLane, command.bizId(), command.requestKey());
                throw new org.dromara.heron.domain.HeronBusinessException(409, "production_request_conflict",
                    "同一请求键对应不同输入");
            }
            log.debug("生产请求幂等命中 taskId={} lane={} status={}", existing.getId(), storedLane, existing.getStatus());
            return receipt(existing);
        }

        long taskId = IdUtil.getSnowflakeNextId();
        IProductionDomain domain = domain(type);
        if (!(domain instanceof org.dromara.heron.api.IProductionObjectScope scope)) {
            throw new org.dromara.heron.domain.HeronBusinessException(503, "production_capability_missing",
                "生产线缺少对象归属校验: " + type);
        }
        domain.lockObject(command.bizId());
        access.requireObject(scope.ownerOf(command.bizId()), type, HeronAccessService.generatePermission(type));
        ProductionReservationVo reservation = domain.reserve(command, actorId, taskId);
        access.requireObject(reservation.ownerId(), type, HeronAccessService.generatePermission(type));

        HeronProductionTask task = new HeronProductionTask();
        task.setId(taskId);
        task.setBizType(type.name());
        task.setProjectType(type == ProductionBizType.article_line ? "ARTICLE" : "VIDEO");
        task.setBizId(command.bizId());
        task.setVersionId(reservation.versionId());
        task.setOwnerId(reservation.ownerId());
        task.setActorId(actorId);
        task.setRequestKey(command.requestKey());
        task.setRequestHash(requestHash);
        task.setInputHash(sha256(reservation.inputJson()));
        task.setInputSnapshot(reservation.inputJson());
        task.setStatus(ProductionStatus.queued.name());
        task.setProgress(0);
        task.setAttemptNo(0);
        if (taskMapper.insert(task) != 1) {
            log.error("生产任务写入失败 taskId={} lane={} bizId={}", taskId, type, command.bizId());
            throw new IllegalStateException("生产任务写入失败");
        }
        // 启动出片计数：有效出片率分母；只记入队成功的任务，不把准入失败算进来。
        metrics.vibeRunOutcome(type.name(), "started");
        // 规划入口：有规划器的线入队即落阶段节点；无规划器的 legacy 线保持空操作，
        // 不强制记账。规划失败只告警，不回滚已入队事实。
        if (runTasks != null) {
            try {
                runTasks.planPipelineTask(task);
            } catch (RuntimeException e) {
                log.warn("Run 执行计划落库失败 taskId={} lane={} reason={}", taskId, type, e.toString());
            }
        }
        auditPlanMissing(type, taskId);
        log.info("生产任务已入队 taskId={} lane={} bizId={} versionId={} requestKey={}",
            taskId, type, command.bizId(), reservation.versionId(), command.requestKey());
        return receipt(task);
    }

    private static String requestHash(ProductionBizType type, ProductionSubmitBo command) {
        return sha256(type.name() + "\n" + command.bizId() + "\n" + command.expectedRevision());
    }

    @Override
    public ProductionTaskVo queryById(long taskId) {
        HeronProductionTask task = taskMapper.selectById(taskId);
        if (task == null) {
            throw new HeronAccessException();
        }
        ProductionBizType type = ProductionBizType.valueOf(task.getBizType());
        access.requireObject(task.getOwnerId(), type,
            type == ProductionBizType.article_line ? "heron:articleProject:query" : "heron:production:query");
        ProductionTaskVo vo = toVo(task);
        vo.setSteps(stepMapper.selectList(QueryBuilder.lambda(HeronTaskStep.class)
                .eq(HeronTaskStep::getTaskId, taskId)
                .orderByAsc(HeronTaskStep::getStartedAt)
                .build())
            .stream().map(this::toStepVo).toList());
        vo.setRunTasks(runTasks(taskId));
        vo.setUsage(usageMapper.selectList(QueryBuilder.lambda(HeronUsageRecord.class)
                .eq(HeronUsageRecord::getTaskId, taskId)
                .orderByAsc(HeronUsageRecord::getCreateTime)
                .build())
            .stream().map(this::toUsageVo).toList());
        vo.setArtifacts(List.of());
        return vo;
    }

    @Override
    public PageResult<ProductionTaskVo> queryPageList(ProductionQueryBo query, PageQuery pageQuery) {
        Long actor = access.requireActor();
        LambdaQueryWrapper<HeronProductionTask> wrapper = QueryBuilder.lambda(HeronProductionTask.class)
            .eq(query.getBizType() != null, HeronProductionTask::getBizType,
                query.getBizType() == null ? null : query.getBizType().name())
            .eq(query.getStatus() != null && !query.getStatus().isBlank(), HeronProductionTask::getStatus, query.getStatus())
            .eq(query.getBizId() != null, HeronProductionTask::getBizId, query.getBizId())
            .orderByDesc(HeronProductionTask::getCreateTime, HeronProductionTask::getId)
            .build();
        if (!LoginHelper.isSuperAdmin(actor)) {
            // 四条视频线共用 newsWork:all，music_video 单独一套；按权限筛出本人可越权查看的线。
            List<String> visible = Arrays.stream(ProductionBizType.values())
                .filter(access::hasAllScope)
                .map(Enum::name).toList();
            if (visible.size() < ProductionBizType.values().length) {
                wrapper.and(scope -> {
                    scope.eq(HeronProductionTask::getOwnerId, actor);
                    if (!visible.isEmpty()) {
                        scope.or().in(HeronProductionTask::getBizType, visible);
                    }
                });
            }
        }
        Page<HeronProductionTask> page = taskMapper.selectPage(pageQuery.build(), wrapper);
        List<ProductionTaskVo> rows = page.getRecords().stream().map(this::toVo).toList();
        return PageResult.build(rows, page.getTotal());
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public ProductionTaskVo cancel(long taskId) {
        HeronProductionTask snapshot = taskMapper.selectById(taskId);
        if (snapshot == null) {
            throw new HeronAccessException();
        }
        ProductionBizType type = ProductionBizType.valueOf(snapshot.getBizType());
        access.requireObject(snapshot.getOwnerId(), type,
            type == ProductionBizType.article_line ? "heron:articleProject:edit" : "heron:production:cancel");
        if (!access.isSelfOrAdmin(snapshot.getActorId())) {
            access.requirePermission(HeronAccessService.generatePermission(type));
        }

        lockLane(type);
        IProductionDomain domain = domain(type);
        domain.lockObject(snapshot.getBizId());
        HeronProductionTask task = taskMapper.lockById(taskId);
        if (task == null) {
            throw new HeronAccessException();
        }
        LocalDateTime now = now();
        if (ProductionStatus.queued.name().equals(task.getStatus())) {
            int affected = taskMapper.lambda()
                .set(HeronProductionTask::getStatus, ProductionStatus.cancelled.name())
                .set(HeronProductionTask::getFinishedAt, now)
                .set(HeronProductionTask::getUpdateTime, now)
                .eq(HeronProductionTask::getId, taskId)
                .eq(HeronProductionTask::getStatus, ProductionStatus.queued.name())
                .updateCount();
            if (affected != 1) {
                log.warn("取消排队任务时状态已变化 taskId={} status={}", taskId, task.getStatus());
                throw new org.dromara.heron.domain.HeronBusinessException(409, "production_state_changed",
                    "任务状态已变化");
            }
            task.setStatus(ProductionStatus.cancelled.name());
            domain.release(task);
            notifications.terminal(task.getId(), type, task.getActorId(), task.getOwnerId(),
                ProductionStatus.cancelled);
            log.info("生产任务已取消 taskId={} lane={} from=queued", taskId, type);
        } else if (ProductionStatus.running.name().equals(task.getStatus())) {
            int affected = taskMapper.lambda()
                .set(HeronProductionTask::getStatus, ProductionStatus.cancelling.name())
                .set(HeronProductionTask::getCancelRequestedAt, now)
                .set(HeronProductionTask::getUpdateTime, now)
                .eq(HeronProductionTask::getId, taskId)
                .eq(HeronProductionTask::getStatus, ProductionStatus.running.name())
                .updateCount();
            if (affected != 1) {
                log.warn("请求取消运行中任务时状态已变化 taskId={} status={}", taskId, task.getStatus());
                throw new org.dromara.heron.domain.HeronBusinessException(409, "production_state_changed",
                    "任务状态已变化");
            }
            log.info("运行中生产任务已请求取消 taskId={} lane={}", taskId, type);
        } else if (ProductionStatus.cancelling.name().equals(task.getStatus())
            && task.getCancelRequestedAt() == null) {
            taskMapper.lambda()
                .set(HeronProductionTask::getCancelRequestedAt, now)
                .set(HeronProductionTask::getUpdateTime, now)
                .eq(HeronProductionTask::getId, taskId)
                .eq(HeronProductionTask::getStatus, ProductionStatus.cancelling.name())
                .isNull(HeronProductionTask::getCancelRequestedAt)
                .update();
            log.info("取消中的生产任务补齐取消时间 taskId={} lane={}", taskId, type);
        }
        return toVo(taskMapper.selectById(taskId));
    }

    /** 新任务账只在新 DAG Run 上存在；旧 Run 没有 Bean 或没有节点时返回空表，不阻断详情。 */
    private List<RunTaskVo> runTasks(long taskId) {
        try {
            IRunTaskService service = domains.getBean(IRunTaskService.class);
            return service == null ? List.of() : service.queryTasks(taskId);
        } catch (org.springframework.beans.BeansException e) {
            return List.of();
        }
    }

    private void validate(ProductionSubmitBo command) {
        if (command == null || command.bizType() == null || command.bizType() == ProductionBizType.vibe_video || command.bizId() <= 0
            || command.requestKey() == null || command.requestKey().isBlank()
            || command.requestKey().length() > 64 || command.expectedRevision() < 0) {
            throw new org.dromara.heron.domain.HeronBusinessException(400, "production_invalid_input",
                "请求参数不合法");
        }
    }

    private void lockLane(ProductionBizType type) {
        if (laneMapper.lockByType(type) == null) {
            throw new IllegalStateException("生产线未初始化: " + type);
        }
    }

    private IProductionDomain domain(ProductionBizType type) {
        String beanName = type.domainBean();
        if (beanName == null) {
            throw new org.dromara.heron.domain.HeronBusinessException(503, "production_capability_missing",
                "生产线不可用: " + type);
        }
        try {
            return domains.getBean(beanName, IProductionDomain.class);
        } catch (org.springframework.beans.BeansException e) {
            log.warn("生产线领域 Bean 不可用 type={} bean={} reason={}", type, beanName, e.toString());
            throw new org.dromara.heron.domain.HeronBusinessException(503, "production_capability_missing",
                "生产线不可用: " + type);
        }
    }

    private ProductionReceiptVo receipt(HeronProductionTask task) {
        return new ProductionReceiptVo(task.getId(), ProductionBizType.valueOf(task.getBizType()),
            task.getBizId(), task.getVersionId(), ProductionStatus.valueOf(task.getStatus()));
    }

    private ProductionTaskVo toVo(HeronProductionTask task) {
        ProductionTaskVo vo = new ProductionTaskVo();
        vo.setId(task.getId());
        vo.setBizType(ProductionBizType.valueOf(task.getBizType()));
        vo.setWorkerQueue(vo.getBizType());
        vo.setBizId(task.getBizId());
        vo.setVersionId(task.getVersionId());
        vo.setStatus(ProductionStatus.valueOf(task.getStatus()));
        vo.setStage(task.getStage());
        vo.setProgress(task.getProgress());
        vo.setAttemptNo(task.getAttemptNo());
        vo.setStartedAt(task.getStartedAt());
        vo.setFinishedAt(task.getFinishedAt());
        vo.setErrorCode(task.getErrorCode());
        vo.setErrorReason(task.getErrorReason());
        // 列表页复用已选列，从冻结快照解析证据来源，不新增 SQL；快照缺失或解析失败留 null，不影响任务视图。
        if (task.getInputSnapshot() != null) {
            try {
                String kind = JSON.readTree(task.getInputSnapshot()).path("kind").asString("");
                vo.setEvidenceSource(kind.isEmpty() ? null : kind);
            } catch (RuntimeException ignored) {
                // 非法快照不阻断列表渲染
                log.debug("任务快照无法解析证据来源 taskId={}", task.getId());
            }
        }
        return vo;
    }

    private ProductionStepVo toStepVo(HeronTaskStep step) {
        ProductionStepVo vo = new ProductionStepVo();
        vo.setStage(step.getStage());
        vo.setStatus(step.getStatus());
        vo.setStartedAt(step.getStartedAt());
        vo.setFinishedAt(step.getFinishedAt());
        vo.setErrorCode(step.getErrorCode());
        vo.setErrorReason(step.getErrorReason());
        vo.setEvidence(parseEvidence(step.getEvidence()));
        return vo;
    }

    private List<ProductionFileVo> parseEvidence(String evidence) {
        if (evidence == null || evidence.isBlank()) {
            return List.of();
        }
        ProductionArtifactVo[] artifacts = JSON.readValue(evidence, ProductionArtifactVo[].class);
        return java.util.Arrays.stream(artifacts)
            .map(a -> new ProductionFileVo(a.artifactId(), a.kind(), a.bytes(), a.sha256(), a.mediaType(), true))
            .toList();
    }

    private ProductionUsageVo toUsageVo(HeronUsageRecord record) {
        ProductionUsageVo vo = new ProductionUsageVo();
        vo.setProvider(record.getProvider());
        vo.setModel(record.getModel());
        vo.setStatus(record.getStatus());
        vo.setInputTokens(record.getInputTokens());
        vo.setOutputTokens(record.getOutputTokens());
        vo.setElapsedMs(record.getElapsedMs());
        return vo;
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    private static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
