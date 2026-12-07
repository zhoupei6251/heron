package org.dromara.heron.content.strategy;

import cn.hutool.core.util.IdUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.StrategySuggestionProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronStrategySuggestion;
import org.dromara.heron.persistence.mapper.HeronStrategySuggestionMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

/**
 * 策略建议(StrategySuggestion)：模型或规则提出的标题、Hook、结构或视觉建议。
 *
 * <p>状态机：{@code PENDING → APPROVED / REJECTED}，后两者终态。入库即 PENDING；
 * 只有人工审批记录采纳人、原因与适用账号后才标记 APPROVED。
 *
 * <p>未审批建议不得被任何生产路径消费：{@link #consumable(String)} 只返回 APPROVED；
 * 本服务不写 Prompt、不改配置，也不提供自动生效入口。生成受
 * {@code heron.content.strategy-suggestion.enabled} 开关控制，默认关闭。
 */
@Service
@RequiredArgsConstructor
public class StrategySuggestionService {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_REJECTED = "REJECTED";

    public static final String TYPE_HEADLINE = "HEADLINE";
    public static final String TYPE_HOOK = "HOOK";
    public static final String TYPE_STRUCTURE = "STRUCTURE";
    public static final String TYPE_VISUAL = "VISUAL";
    private static final Set<String> TYPES =
        Set.of(TYPE_HEADLINE, TYPE_HOOK, TYPE_STRUCTURE, TYPE_VISUAL);
    private static final List<String> LINES = List.of("article", "news");
    private static final String SCHEMA_VERSION = "strategy-suggestion/1";

    private final HeronStrategySuggestionMapper suggestions;
    private final StrategySuggestionProperties properties;

    /** 待人工审批的建议，新的在前；仅供审批台读取，不是生产消费入口。 */
    public List<HeronStrategySuggestion> pending() {
        return suggestions.selectList(QueryBuilder.lambda(HeronStrategySuggestion.class)
            .eq(HeronStrategySuggestion::getStatus, STATUS_PENDING)
            .orderByDesc(HeronStrategySuggestion::getCreatedAt).build());
    }

    /**
     * 生产路径唯一允许读取的入口：只返回 APPROVED 建议。
     *
     * @param accountId 适用账号；传 null 不按账号过滤。全局建议（适用账号为空）对所有账号可用。
     */
    public List<HeronStrategySuggestion> consumable(String accountId) {
        // 状态过滤在查询与内存双保险：未审批/已驳回建议绝不出现在生产消费清单。
        return suggestions.selectList(QueryBuilder.lambda(HeronStrategySuggestion.class)
            .eq(HeronStrategySuggestion::getStatus, STATUS_APPROVED)
            .build()).stream()
            .filter(row -> STATUS_APPROVED.equals(row.getStatus()))
            .filter(row -> row.getApplicableAccountId() == null || row.getApplicableAccountId().isBlank()
                || row.getApplicableAccountId().equals(accountId))
            .toList();
    }

    /**
     * 提交一条建议入库，状态 PENDING。
     *
     * @throws HeronBusinessException 生成开关关闭（409 {@code strategy_suggestion_disabled}）、
     *         类型/业务线/内容非法（400 {@code strategy_suggestion_invalid}）
     */
    @Transactional(rollbackFor = Exception.class)
    public HeronStrategySuggestion propose(Proposal proposal) {
        if (!properties.isEnabled()) {
            throw new HeronBusinessException(409, "strategy_suggestion_disabled",
                "策略建议生成开关关闭（heron.content.strategy-suggestion.enabled=false）");
        }
        if (proposal == null) {
            throw new HeronBusinessException(400, "strategy_suggestion_invalid", "建议内容不能为空");
        }
        String line = normalize(proposal.line());
        String type = normalize(proposal.suggestionType());
        String claim = proposal.claimText() == null ? "" : proposal.claimText().strip();
        if (!LINES.contains(line) || !TYPES.contains(type) || claim.isEmpty() || claim.length() > 500) {
            throw new HeronBusinessException(400, "strategy_suggestion_invalid",
                "业务线、建议类型或建议内容不合法（内容 1-500 字）");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronStrategySuggestion row = new HeronStrategySuggestion();
        row.setId(IdUtil.getSnowflakeNextId());
        row.setSchemaVersion(SCHEMA_VERSION);
        row.setLine(line);
        row.setSuggestionType(type);
        row.setDimension(proposal.dimension() == null ? null : proposal.dimension().strip());
        row.setBucketValue(proposal.bucketValue() == null ? null : proposal.bucketValue().strip());
        row.setClaimText(claim);
        row.setBasisJson(proposal.basisJson());
        row.setSource(proposal.source() == null ? "rule" : proposal.source().strip());
        row.setApplicableAccountId(proposal.applicableAccountId() == null ? null
            : proposal.applicableAccountId().strip());
        row.setStatus(STATUS_PENDING);
        row.setCreatedBy(proposal.createdBy());
        row.setCreatedAt(now);
        if (suggestions.insert(row) != 1) {
            throw new HeronBusinessException(409, "strategy_suggestion_write", "建议写入失败");
        }
        return row;
    }

    /** 人工批准：PENDING → APPROVED，记录采纳人、原因与适用账号。 */
    @Transactional(rollbackFor = Exception.class)
    public HeronStrategySuggestion approve(long id, Long approver, String reason, String applicableAccountId) {
        return decide(id, approver, reason, applicableAccountId, STATUS_APPROVED);
    }

    /** 人工驳回：PENDING → REJECTED，记录审批人与原因。 */
    @Transactional(rollbackFor = Exception.class)
    public HeronStrategySuggestion reject(long id, Long approver, String reason) {
        return decide(id, approver, reason, null, STATUS_REJECTED);
    }

    private HeronStrategySuggestion decide(long id, Long approver, String reason,
                                           String applicableAccountId, String targetStatus) {
        if (approver == null) {
            throw new HeronBusinessException(400, "strategy_suggestion_invalid", "审批人不能为空");
        }
        String normalizedReason = reason == null ? "" : reason.strip();
        if (normalizedReason.isEmpty() || normalizedReason.length() > 500) {
            throw new HeronBusinessException(400, "strategy_suggestion_invalid", "审批原因不能为空且不超过 500 字");
        }
        HeronStrategySuggestion row = suggestions.selectById(id);
        if (row == null) {
            throw new HeronBusinessException(404, "strategy_suggestion_not_found", "建议不存在");
        }
        if (!STATUS_PENDING.equals(row.getStatus())) {
            throw new HeronBusinessException(409, "strategy_suggestion_state_conflict",
                "只有待审批建议可以审批，当前状态：" + row.getStatus());
        }
        row.setStatus(targetStatus);
        row.setDecidedBy(approver);
        row.setDecidedAt(LocalDateTime.now(ZoneOffset.UTC));
        row.setDecideReason(normalizedReason);
        if (STATUS_APPROVED.equals(targetStatus) && applicableAccountId != null && !applicableAccountId.isBlank()) {
            row.setApplicableAccountId(applicableAccountId.strip());
        }
        suggestions.updateById(row);
        return row;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.strip();
    }

    /** 一条待入库建议。 */
    public record Proposal(String line, String suggestionType, String dimension, String bucketValue,
                           String claimText, String basisJson, String source, String applicableAccountId,
                           Long createdBy) {
    }
}
