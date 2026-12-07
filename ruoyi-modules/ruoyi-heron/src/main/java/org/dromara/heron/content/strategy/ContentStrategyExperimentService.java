package org.dromara.heron.content.strategy;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.StrategyExperimentProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronContentStrategyAssignment;
import org.dromara.heron.domain.HeronContentStrategyExperiment;
import org.dromara.heron.persistence.mapper.HeronContentStrategyAssignmentMapper;
import org.dromara.heron.persistence.mapper.HeronContentStrategyExperimentMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/**
 * 内容策略实验(ContentStrategyExperiment)：版本化单变量对照的生命周期、确定性分配与读侧隔离。
 *
 * <p>状态机：{@code DRAFT → APPROVED → RUNNING → FROZEN / STOPPED}。
 * <ul>
 *   <li>一次只允许改一个约定变量；多变量配置直接拒绝。</li>
 *   <li>只有人工 {@code APPROVED}（记录批准人/原因）的实验才能进入 {@code RUNNING}。</li>
 *   <li>分配按「账号 + 实验 + 版本」稳定哈希确定性计算，落库为准；同账号同实验同版本唯一。</li>
 *   <li>同账号同一时间只允许参与一个 RUNNING 实验，避免跨实验污染主策略。</li>
 *   <li>已有发布回执（{@code publicationRef} 非空）后，改变量或改分配一律拒绝
 *       （稳定错误码 {@code content_strategy_experiment_frozen}）。</li>
 * </ul>
 *
 * <p>实验变量只作用于被分配账号；未分配账号读到的仍是对照值/主策略默认值。开关
 * {@code heron.content.strategy-experiment.enabled} 默认 false：关闭时不分配、不读实验变量，
 * 生产 Prompt 与旧行为逐字一致。本服务不自动改 Prompt、不改主策略配置。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ContentStrategyExperimentService {

    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_FROZEN = "FROZEN";
    public static final String STATUS_STOPPED = "STOPPED";

    public static final String ARM_CONTROL = "CONTROL";
    public static final String ARM_TREATMENT = "TREATMENT";

    private static final List<String> LINES = List.of("article", "news");
    private static final List<String> ACTIVE_STATUSES = List.of(STATUS_APPROVED, STATUS_RUNNING);

    private final HeronContentStrategyExperimentMapper experiments;
    private final HeronContentStrategyAssignmentMapper assignments;
    private final StrategyExperimentProperties properties;

    // ------------------------------------------------------------------ 创建 / 审批 / 启动

    /**
     * 起草一个实验（DRAFT）。开关关闭时拒收；多变量、非法业务线/窗口/变量键拒收。
     */
    @Transactional(rollbackFor = Exception.class)
    public HeronContentStrategyExperiment create(Proposal proposal, Long actor) {
        requireEnabled();
        validateProposal(proposal);
        Map.Entry<String, String> variable = proposal.variables().entrySet().iterator().next();
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronContentStrategyExperiment row = new HeronContentStrategyExperiment();
        row.setId(IdUtil.getSnowflakeNextId());
        row.setName(proposal.name().strip());
        row.setLine(proposal.line().strip());
        row.setVariableKey(variable.getKey().strip());
        row.setVariableValue(variable.getValue().strip());
        row.setControlValue(proposal.controlValue().strip());
        row.setStatus(STATUS_DRAFT);
        row.setExperimentVersion(1);
        row.setSampleThreshold(proposal.sampleThreshold());
        row.setObservationWindow(proposal.observationWindow().strip());
        row.setCreatedBy(actor);
        row.setCreatedAt(now);
        if (experiments.insert(row) != 1) {
            throw new HeronBusinessException(409, "content_strategy_experiment_write", "实验写入失败");
        }
        return row;
    }

    /** 人工批准：DRAFT → APPROVED，记录批准人与原因。 */
    @Transactional(rollbackFor = Exception.class)
    public HeronContentStrategyExperiment approve(long experimentId, Long approver, String reason) {
        if (approver == null) {
            throw new HeronBusinessException(400, "content_strategy_experiment_invalid", "批准人不能为空");
        }
        String normalizedReason = reason == null ? "" : reason.strip();
        if (normalizedReason.isEmpty() || normalizedReason.length() > 500) {
            throw new HeronBusinessException(400, "content_strategy_experiment_invalid", "批准原因不能为空且不超过 500 字");
        }
        HeronContentStrategyExperiment row = requireExperiment(experimentId);
        if (!STATUS_DRAFT.equals(row.getStatus())) {
            throw new HeronBusinessException(409, "content_strategy_experiment_state_conflict",
                "只有 DRAFT 实验可以批准，当前状态：" + row.getStatus());
        }
        row.setStatus(STATUS_APPROVED);
        row.setApprovedBy(approver);
        row.setApprovedAt(LocalDateTime.now(ZoneOffset.UTC));
        row.setApproveReason(normalizedReason);
        experiments.updateById(row);
        return row;
    }

    /** 启动：APPROVED → RUNNING，冻结变量与版本快照。开关关闭时拒收。 */
    @Transactional(rollbackFor = Exception.class)
    public HeronContentStrategyExperiment start(long experimentId, Long actor) {
        requireEnabled();
        HeronContentStrategyExperiment row = requireExperiment(experimentId);
        if (!STATUS_APPROVED.equals(row.getStatus())) {
            throw new HeronBusinessException(409, "content_strategy_experiment_state_conflict",
                "只有人工批准(APPROVED)的实验可以启动，当前状态：" + row.getStatus());
        }
        row.setStatus(STATUS_RUNNING);
        experiments.updateById(row);
        log.info("策略实验启动 experimentId={} version={} variable={}", experimentId,
            row.getExperimentVersion(), row.getVariableKey());
        return row;
    }

    /** 停止：APPROVED / RUNNING → STOPPED（终态）。 */
    @Transactional(rollbackFor = Exception.class)
    public HeronContentStrategyExperiment stop(long experimentId, Long actor) {
        HeronContentStrategyExperiment row = requireExperiment(experimentId);
        if (!ACTIVE_STATUSES.contains(row.getStatus())) {
            throw new HeronBusinessException(409, "content_strategy_experiment_state_conflict",
                "只有 APPROVED/RUNNING 实验可以停止，当前状态：" + row.getStatus());
        }
        row.setStatus(STATUS_STOPPED);
        experiments.updateById(row);
        return row;
    }

    // ------------------------------------------------------------------ 分配（落库为准）

    /**
     * 把账号分配进实验。已有分配直接回读库行（库为准，不在内存重算覆盖）；
     * 同账号已有另一个 RUNNING 实验的分配时拒绝。
     */
    @Transactional(rollbackFor = Exception.class)
    public HeronContentStrategyAssignment assign(long experimentId, String accountId) {
        requireEnabled();
        String normalizedAccount = accountId == null ? "" : accountId.strip();
        if (normalizedAccount.isEmpty()) {
            throw new HeronBusinessException(400, "content_strategy_experiment_invalid", "账号不能为空");
        }
        HeronContentStrategyExperiment experiment = requireExperiment(experimentId);
        if (!STATUS_RUNNING.equals(experiment.getStatus())) {
            throw new HeronBusinessException(409, "content_strategy_experiment_state_conflict",
                "只有 RUNNING 实验可以分配账号，当前状态：" + experiment.getStatus());
        }
        HeronContentStrategyAssignment existing = assignments.selectOne(QueryBuilder.lambda(
                HeronContentStrategyAssignment.class)
            .eq(HeronContentStrategyAssignment::getExperimentId, experimentId)
            .eq(HeronContentStrategyAssignment::getExperimentVersion, experiment.getExperimentVersion())
            .eq(HeronContentStrategyAssignment::getAccountId, normalizedAccount).build());
        if (existing != null) {
            return existing;
        }
        rejectIfAccountBusy(normalizedAccount, experimentId);

        String seed = assignmentSeed(experimentId, experiment.getExperimentVersion(), normalizedAccount);
        HeronContentStrategyAssignment row = new HeronContentStrategyAssignment();
        row.setId(IdUtil.getSnowflakeNextId());
        row.setExperimentId(experimentId);
        row.setExperimentVersion(experiment.getExperimentVersion());
        row.setAccountId(normalizedAccount);
        row.setArm(deterministicArm(seed));
        row.setAssignmentKey(DigestUtil.sha256Hex(seed));
        row.setAssignedAt(LocalDateTime.now(ZoneOffset.UTC));
        if (assignments.insert(row) != 1) {
            throw new HeronBusinessException(409, "content_strategy_experiment_write", "分配写入失败");
        }
        return row;
    }

    // ------------------------------------------------------------------ 读侧（隔离）

    /** 生产路径唯一可读入口：返回账号当前生效的实验分配；关闭/未分配返回 null。 */
    public HeronContentStrategyAssignment resolveAssignment(String accountId) {
        if (!properties.isEnabled()) {
            return null;
        }
        String normalizedAccount = accountId == null ? "" : accountId.strip();
        if (normalizedAccount.isEmpty()) {
            return null;
        }
        List<HeronContentStrategyAssignment> rows = assignments.selectList(QueryBuilder.lambda(
            HeronContentStrategyAssignment.class)
            .eq(HeronContentStrategyAssignment::getAccountId, normalizedAccount).build());
        for (HeronContentStrategyAssignment row : rows) {
            if (!normalizedAccount.equals(row.getAccountId())) {
                continue;
            }
            HeronContentStrategyExperiment experiment = experiments.selectById(row.getExperimentId());
            if (experiment != null && STATUS_RUNNING.equals(experiment.getStatus())) {
                return row;
            }
        }
        return null;
    }

    /**
     * 解析账号本次生效的实验变量；未分配/开关关闭返回 null（调用方沿用对照值/主策略默认值）。
     * 对照组返回对照值，实验组返回实验值；未分配账号不会读到实验取值。
     */
    public ResolvedVariable resolveVariable(String accountId) {
        HeronContentStrategyAssignment assignment = resolveAssignment(accountId);
        if (assignment == null) {
            return null;
        }
        HeronContentStrategyExperiment experiment = experiments.selectById(assignment.getExperimentId());
        if (experiment == null) {
            return null;
        }
        String effectiveValue = ARM_TREATMENT.equals(assignment.getArm())
            ? experiment.getVariableValue() : experiment.getControlValue();
        return new ResolvedVariable(experiment.getId(), assignment.getId(), experiment.getExperimentVersion(),
            assignment.getArm(), experiment.getVariableKey(), effectiveValue);
    }

    /**
     * 实验 Prompt 块：开关关闭、未分配或对照组时返回原 Prompt 逐字不变；
     * 仅实验组(TREATMENT)追加单一约定变量的约束块。
     */
    public String promptWithExperiment(String basePrompt, String accountId) {
        ResolvedVariable variable = resolveVariable(accountId);
        if (variable == null || !ARM_TREATMENT.equals(variable.arm())) {
            return basePrompt;
        }
        return basePrompt + "\n\n---\n\n## 实验约束（变量 " + variable.variableKey() + "="
            + variable.effectiveValue() + "；实验快照 v" + variable.experimentVersion()
            + "；只作用于本账号本批次，不改主策略默认值）";
    }

    // ------------------------------------------------------------------ 冻结与回执关联

    /**
     * 把分配绑定到发布回执/冻结包引用；同一引用幂等。绑定后改变量、改分配一律拒绝。
     */
    @Transactional(rollbackFor = Exception.class)
    public HeronContentStrategyAssignment bindPublication(long assignmentId, String publicationRef) {
        HeronContentStrategyAssignment row = requireAssignment(assignmentId);
        String normalizedRef = publicationRef == null ? "" : publicationRef.strip();
        if (normalizedRef.isEmpty()) {
            throw new HeronBusinessException(400, "content_strategy_experiment_invalid", "发布回执引用不能为空");
        }
        if (row.getPublicationRef() != null && !row.getPublicationRef().isBlank()) {
            if (!row.getPublicationRef().equals(normalizedRef)) {
                throw frozen("已有发布回执，实验身份不可重写");
            }
            return row;
        }
        row.setPublicationRef(normalizedRef);
        row.setFrozenAt(LocalDateTime.now(ZoneOffset.UTC));
        assignments.updateById(row);
        return row;
    }

    /**
     * 改写实验变量（仅冻结前可改）。RUNNING/FROZEN/STOPPED 或已有回执的实验拒绝。
     */
    @Transactional(rollbackFor = Exception.class)
    public HeronContentStrategyExperiment changeVariables(long experimentId, Proposal proposal, Long actor) {
        HeronContentStrategyExperiment row = requireExperiment(experimentId);
        ensureMutable(row);
        validateProposal(proposal);
        Map.Entry<String, String> variable = proposal.variables().entrySet().iterator().next();
        row.setName(proposal.name().strip());
        row.setLine(proposal.line().strip());
        row.setVariableKey(variable.getKey().strip());
        row.setVariableValue(variable.getValue().strip());
        row.setControlValue(proposal.controlValue().strip());
        row.setSampleThreshold(proposal.sampleThreshold());
        row.setObservationWindow(proposal.observationWindow().strip());
        row.setExperimentVersion(row.getExperimentVersion() + 1);
        experiments.updateById(row);
        return row;
    }

    /**
     * 改写分配归属（仅冻结前可改）；已有回执的分配拒绝。
     */
    @Transactional(rollbackFor = Exception.class)
    public HeronContentStrategyAssignment reassign(long assignmentId, String newAccountId) {
        HeronContentStrategyAssignment row = requireAssignment(assignmentId);
        if (row.getPublicationRef() != null && !row.getPublicationRef().isBlank()) {
            throw frozen("已有发布回执，分配身份不可重写");
        }
        String normalizedAccount = newAccountId == null ? "" : newAccountId.strip();
        if (normalizedAccount.isEmpty()) {
            throw new HeronBusinessException(400, "content_strategy_experiment_invalid", "账号不能为空");
        }
        row.setAccountId(normalizedAccount);
        assignments.updateById(row);
        return row;
    }

    // ------------------------------------------------------------------ 内部守卫

    /** 冻结前可改：没有任何分配挂着发布回执，且状态未进入 RUNNING 终态链。 */
    private void ensureMutable(HeronContentStrategyExperiment row) {
        List<HeronContentStrategyAssignment> bound = assignments.selectList(QueryBuilder.lambda(
                HeronContentStrategyAssignment.class)
            .eq(HeronContentStrategyAssignment::getExperimentId, row.getId())
            .isNotNull(HeronContentStrategyAssignment::getPublicationRef).build());
        if (!bound.isEmpty()) {
            throw frozen("已有发布回执，实验变量不可重写");
        }
        if (STATUS_RUNNING.equals(row.getStatus()) || STATUS_FROZEN.equals(row.getStatus())
            || STATUS_STOPPED.equals(row.getStatus())) {
            throw new HeronBusinessException(409, "content_strategy_experiment_state_conflict",
                "实验已进入 " + row.getStatus() + "，变量不可修改");
        }
    }

    private void rejectIfAccountBusy(String accountId, long currentExperimentId) {
        List<HeronContentStrategyAssignment> rows = assignments.selectList(QueryBuilder.lambda(
            HeronContentStrategyAssignment.class)
            .eq(HeronContentStrategyAssignment::getAccountId, accountId).build());
        for (HeronContentStrategyAssignment other : rows) {
            if (other.getExperimentId() == currentExperimentId) {
                continue;
            }
            HeronContentStrategyExperiment otherExperiment = experiments.selectById(other.getExperimentId());
            if (otherExperiment != null && STATUS_RUNNING.equals(otherExperiment.getStatus())) {
                throw new HeronBusinessException(409, "content_strategy_experiment_account_busy",
                    "账号已参与另一个 RUNNING 实验 " + other.getExperimentId() + "，不得同时分组");
            }
        }
    }

    private void requireEnabled() {
        if (!properties.isEnabled()) {
            throw new HeronBusinessException(409, "content_strategy_experiment_disabled",
                "策略实验开关关闭（heron.content.strategy-experiment.enabled=false）");
        }
    }

    private void validateProposal(Proposal proposal) {
        if (proposal == null) {
            throw new HeronBusinessException(400, "content_strategy_experiment_invalid", "实验配置不能为空");
        }
        String line = proposal.line() == null ? "" : proposal.line().strip();
        if (!LINES.contains(line)) {
            throw new HeronBusinessException(400, "content_strategy_experiment_invalid", "业务线必须是 article / news");
        }
        String name = proposal.name() == null ? "" : proposal.name().strip();
        if (name.isEmpty() || name.length() > 128) {
            throw new HeronBusinessException(400, "content_strategy_experiment_invalid", "实验名称不能为空且不超过 128 字");
        }
        Map<String, String> variables = proposal.variables();
        if (variables == null || variables.size() != 1) {
            throw new HeronBusinessException(400, "content_strategy_experiment_single_variable",
                "一次只允许改一个约定变量，多变量配置被拒绝");
        }
        Map.Entry<String, String> variable = variables.entrySet().iterator().next();
        String key = variable.getKey() == null ? "" : variable.getKey().strip();
        String value = variable.getValue() == null ? "" : variable.getValue().strip();
        if (!StrategyDimensions.allowed(key)) {
            throw new HeronBusinessException(400, "content_strategy_experiment_invalid", "变量键不在白名单：" + key);
        }
        if (value.isEmpty() || value.length() > 500) {
            throw new HeronBusinessException(400, "content_strategy_experiment_invalid", "实验组取值不能为空且不超过 500 字");
        }
        String controlValue = proposal.controlValue() == null ? "" : proposal.controlValue().strip();
        if (controlValue.isEmpty() || controlValue.length() > 500) {
            throw new HeronBusinessException(400, "content_strategy_experiment_invalid", "对照值不能为空且不超过 500 字");
        }
        if (proposal.sampleThreshold() == null || proposal.sampleThreshold() <= 0) {
            throw new HeronBusinessException(400, "content_strategy_experiment_invalid", "样本阈值必须为正整数");
        }
        if (!MetricCapturePlanner.isValidWindow(proposal.observationWindow())) {
            throw new HeronBusinessException(400, "content_strategy_experiment_invalid", "观察窗口必须是 24h / 72h / 7d");
        }
    }

    private HeronContentStrategyExperiment requireExperiment(long experimentId) {
        HeronContentStrategyExperiment row = experiments.selectById(experimentId);
        if (row == null) {
            throw new HeronBusinessException(404, "content_strategy_experiment_not_found", "实验不存在");
        }
        return row;
    }

    private HeronContentStrategyAssignment requireAssignment(long assignmentId) {
        HeronContentStrategyAssignment row = assignments.selectById(assignmentId);
        if (row == null) {
            throw new HeronBusinessException(404, "content_strategy_experiment_not_found", "分配不存在");
        }
        return row;
    }

    private static HeronBusinessException frozen(String message) {
        return new HeronBusinessException(409, "content_strategy_experiment_frozen", message);
    }

    /** 确定性分配种子：账号 + 实验 + 版本；同输入必得同一分组。 */
    static String assignmentSeed(long experimentId, int version, String accountId) {
        return experimentId + ":" + version + ":" + accountId;
    }

    /** SHA-256 首 nibble 奇偶定组：偶 → CONTROL，奇 → TREATMENT；无随机源、无会话状态。 */
    static String deterministicArm(String seed) {
        String hex = DigestUtil.sha256Hex(seed);
        int nibble = Integer.parseInt(hex.substring(0, 1), 16);
        return (nibble & 1) == 0 ? ARM_CONTROL : ARM_TREATMENT;
    }

    /** 一条实验配置提案：{@code variables} 必须恰好一个键值对。 */
    public record Proposal(String name, String line, Map<String, String> variables, String controlValue,
                           Integer sampleThreshold, String observationWindow, Long createdBy) {
    }

    /** 生产读侧解析结果：生效变量与实验身份快照。 */
    public record ResolvedVariable(Long experimentId, Long assignmentId, Integer experimentVersion,
                                   String arm, String variableKey, String effectiveValue) {
    }
}
