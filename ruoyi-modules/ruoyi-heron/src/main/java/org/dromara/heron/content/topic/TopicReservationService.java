package org.dromara.heron.content.topic;

import cn.hutool.core.util.IdUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.TopicEngineProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.domain.HeronTopicDecision;
import org.dromara.heron.domain.HeronTopicReservation;
import org.dromara.heron.persistence.mapper.HeronTopicDecisionMapper;
import org.dromara.heron.persistence.mapper.HeronTopicMapper;
import org.dromara.heron.persistence.mapper.HeronTopicReservationMapper;
import org.dromara.heron.kernel.observability.RunMetrics;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/** 同账号、产品线、主题、角度的唯一认领；消费与项目创建同事务。 */
@Service
@RequiredArgsConstructor
public class TopicReservationService {

    private final HeronTopicMapper topics;
    private final HeronTopicReservationMapper reservations;
    private final HeronTopicDecisionMapper decisions;
    private final TopicEngineProperties policy;

    @Autowired(required = false)
    private RunMetrics metrics;

    @Transactional(rollbackFor = Exception.class)
    public HeronTopicReservation claim(long topicId, String line, String accountId, String angle, long actor) {
        return claim(topicId, line, accountId, angle, null, null, null, actor);
    }

    /**
     * 从冻结 Decision 认领：主题、产品线、账号、角度都必须与 Decision 完全一致。
     *
     * @param decisionId 选题决策
     * @param actor      操作者
     * @return ACTIVE 认领；同键已存在时返回赢家
     */
    @Transactional(rollbackFor = Exception.class)
    public HeronTopicReservation claimDecision(long decisionId, long actor) {
        HeronTopicDecision decision = decisions.selectById(decisionId);
        if (decision == null) throw new HeronBusinessException(404, "topic_decision_not_found", "选题决策不存在");
        if (!"ELIGIBLE".equals(decision.getDecision())) {
            throw new HeronBusinessException(409, "topic_decision_not_eligible", "该决策不是 ELIGIBLE，不能认领");
        }
        return claim(decision.getTopicId(), decision.getLine(), decision.getAccountId(), decision.getAngle(),
            decision.getSnapshotId(), decision.getSnapshotItemId(), decision.getId(), actor);
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronTopicReservation claim(long topicId, String line, String accountId, String angle,
                                       Long snapshotId, Long snapshotItemId, Long decisionId, long actor) {
        HeronTopic topic = topics.selectById(topicId);
        if (topic == null || !"ACTIVE".equals(topic.getStatus())) {
            throw new HeronBusinessException(404, "topic_not_available", "主题不存在或不可认领");
        }
        String normalizedLine = line == null ? "ARTICLE" : line.strip().toUpperCase();
        if (!List.of("ARTICLE", "VIDEO").contains(normalizedLine)) {
            throw new HeronBusinessException(400, "topic_reservation_line", "产品线必须是 ARTICLE/VIDEO");
        }
        if (accountId == null || !accountId.matches("[a-z][a-z0-9-]{0,63}")) {
            throw new HeronBusinessException(400, "topic_reservation_account", "账号别名不合法");
        }
        String resolvedAngle = angle == null || angle.isBlank() ? topic.getTitle() : angle.strip();
        String angleHash = TopicNormalizer.angleHash(resolvedAngle);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        HeronTopicReservation existing = reservations.selectOne(QueryBuilder.lambda(HeronTopicReservation.class)
            .eq(HeronTopicReservation::getTopicId, topicId).eq(HeronTopicReservation::getLine, normalizedLine)
            .eq(HeronTopicReservation::getAccountId, accountId).eq(HeronTopicReservation::getAngleHash, angleHash)
            .eq(HeronTopicReservation::getStatus, "ACTIVE").build());
        if (existing != null && existing.getExpiresAt().isAfter(now)) {
            if (decisionId != null && existing.getDecisionId() != null
                && !decisionId.equals(existing.getDecisionId())) {
                throw new HeronBusinessException(409, "topic_reservation_decision_conflict",
                    "同角度已有其他决策的 ACTIVE 认领");
            }
            // 旧认领没有决策身份时补写，不重复插入第二个 ACTIVE。
            if (decisionId != null && existing.getDecisionId() == null) {
                reservations.lambda()
                    .set(HeronTopicReservation::getSnapshotId, snapshotId)
                    .set(HeronTopicReservation::getSnapshotItemId, snapshotItemId)
                    .set(HeronTopicReservation::getDecisionId, decisionId)
                    .set(HeronTopicReservation::getUpdateBy, actor)
                    .set(HeronTopicReservation::getUpdateTime, now)
                    .eq(HeronTopicReservation::getId, existing.getId())
                    .eq(HeronTopicReservation::getStatus, "ACTIVE")
                    .update();
                return reservations.selectById(existing.getId());
            }
            return existing;
        }
        if (existing != null) {
            // 只有仍为 ACTIVE 的旧认领才能过期；并发释放/消费时不覆盖赢家。
            int expired = reservations.lambda()
                .set(HeronTopicReservation::getStatus, "EXPIRED")
                .set(HeronTopicReservation::getUpdateBy, actor)
                .set(HeronTopicReservation::getUpdateTime, now)
                .eq(HeronTopicReservation::getId, existing.getId())
                .eq(HeronTopicReservation::getStatus, "ACTIVE")
                .updateCount();
            if (expired != 1) {
                if (metrics != null) metrics.reservationConflict("expire_race");
                HeronTopicReservation winner = findActive(topicId, normalizedLine, accountId, angleHash);
                if (winner != null) return winner;
            }
        }
        HeronTopicReservation reservation = new HeronTopicReservation();
        reservation.setId(IdUtil.getSnowflakeNextId());
        reservation.setTopicId(topicId);
        reservation.setSnapshotId(snapshotId);
        reservation.setSnapshotItemId(snapshotItemId);
        reservation.setDecisionId(decisionId);
        reservation.setLine(normalizedLine);
        reservation.setAccountId(accountId);
        reservation.setAngleHash(angleHash);
        reservation.setStatus("ACTIVE");
        reservation.setExpiresAt(now.plusMinutes(Math.max(5, policy.getReservationMinutes())));
        reservation.setCreateBy(actor);
        reservation.setUpdateBy(actor);
        reservation.setCreateTime(now);
        reservation.setUpdateTime(now);
        try {
            reservations.insert(reservation);
        } catch (DuplicateKeyException e) {
            if (metrics != null) metrics.reservationConflict("duplicate_active");
            HeronTopicReservation winner = findActive(topicId, normalizedLine, accountId, angleHash);
            if (winner == null) throw e;
            return winner;
        }
        return reservation;
    }

    private HeronTopicReservation findActive(long topicId, String line, String accountId, String angleHash) {
        return reservations.selectOne(QueryBuilder.lambda(HeronTopicReservation.class)
            .eq(HeronTopicReservation::getTopicId, topicId).eq(HeronTopicReservation::getLine, line)
            .eq(HeronTopicReservation::getAccountId, accountId).eq(HeronTopicReservation::getAngleHash, angleHash)
            .eq(HeronTopicReservation::getStatus, "ACTIVE").build());
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronTopicReservation consume(long reservationId, long projectId, long actor) {
        return consume(reservationId, projectId, null, actor);
    }

    /**
     * 消费认领并绑定项目。
     *
     * @param expectedTopicId 非空时要求认领主题一致，防止“拿 A 主题的认领建 B 主题项目”
     */
    @Transactional(rollbackFor = Exception.class)
    public HeronTopicReservation consume(long reservationId, long projectId, Long expectedTopicId, long actor) {
        HeronTopicReservation reservation = require(reservationId);
        if (expectedTopicId != null && !expectedTopicId.equals(reservation.getTopicId())) {
            throw new HeronBusinessException(409, "topic_reservation_topic_mismatch", "认领与项目主题不一致");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int affected = reservations.lambda()
            .set(HeronTopicReservation::getStatus, "CONSUMED")
            .set(HeronTopicReservation::getProjectId, projectId)
            .set(HeronTopicReservation::getUpdateBy, actor)
            .set(HeronTopicReservation::getUpdateTime, now)
            .eq(HeronTopicReservation::getId, reservationId)
            .eq(HeronTopicReservation::getStatus, "ACTIVE")
            .gt(HeronTopicReservation::getExpiresAt, now)
            .updateCount();
        if (affected != 1) {
            HeronTopicReservation current = require(reservationId);
            if ("CONSUMED".equals(current.getStatus()) && java.util.Objects.equals(projectId, current.getProjectId())) {
                // 同一项目重试消费是幂等的；换成另一个项目必须冲突。
                return current;
            }
            if ("ACTIVE".equals(current.getStatus()) && !current.getExpiresAt().isAfter(now)) {
                // 过期是确定状态，顺手收口；并发消费则保持 CONSUMED 不动。
                reservations.lambda()
                    .set(HeronTopicReservation::getStatus, "EXPIRED")
                    .set(HeronTopicReservation::getUpdateBy, actor)
                    .set(HeronTopicReservation::getUpdateTime, now)
                    .eq(HeronTopicReservation::getId, reservationId)
                    .eq(HeronTopicReservation::getStatus, "ACTIVE")
                    .update();
                throw new HeronBusinessException(409, "topic_reservation_expired", "认领已过期，请重新认领");
            }
            throw new HeronBusinessException(409, "topic_reservation_not_active", "认领已消费或释放");
        }
        return reservations.selectById(reservationId);
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronTopicReservation release(long reservationId, long actor) {
        HeronTopicReservation reservation = require(reservationId);
        if (!"ACTIVE".equals(reservation.getStatus())) return reservation;
        reservations.lambda()
            .set(HeronTopicReservation::getStatus, "RELEASED")
            .set(HeronTopicReservation::getUpdateBy, actor)
            .set(HeronTopicReservation::getUpdateTime, LocalDateTime.now(ZoneOffset.UTC))
            .eq(HeronTopicReservation::getId, reservationId)
            .eq(HeronTopicReservation::getStatus, "ACTIVE")
            .update();
        return reservations.selectById(reservationId);
    }

    public List<HeronTopicReservation> active(String accountId) {
        var query = QueryBuilder.lambda(HeronTopicReservation.class).eq(HeronTopicReservation::getStatus, "ACTIVE");
        if (accountId != null && !accountId.isBlank()) query.eq(HeronTopicReservation::getAccountId, accountId);
        return reservations.selectList(query.orderByDesc(HeronTopicReservation::getCreateTime).build());
    }

    private HeronTopicReservation require(long id) {
        HeronTopicReservation reservation = reservations.selectById(id);
        if (reservation == null) {
            throw new HeronBusinessException(404, "topic_reservation_not_found", "认领不存在");
        }
        return reservation;
    }
}
