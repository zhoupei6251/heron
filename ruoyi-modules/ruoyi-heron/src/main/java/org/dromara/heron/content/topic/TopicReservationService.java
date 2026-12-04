package org.dromara.heron.content.topic;

import cn.hutool.core.util.IdUtil;
import lombok.RequiredArgsConstructor;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.TopicEngineProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.domain.HeronTopicReservation;
import org.dromara.heron.persistence.mapper.HeronTopicMapper;
import org.dromara.heron.persistence.mapper.HeronTopicReservationMapper;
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
    private final TopicEngineProperties policy;

    @Transactional(rollbackFor = Exception.class)
    public HeronTopicReservation claim(long topicId, String line, String accountId, String angle, long actor) {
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
        if (existing != null && existing.getExpiresAt().isAfter(now)) return existing;
        if (existing != null) {
            existing.setStatus("EXPIRED");
            existing.setUpdateBy(actor);
            existing.setUpdateTime(now);
            reservations.updateById(existing);
        }
        HeronTopicReservation reservation = new HeronTopicReservation();
        reservation.setId(IdUtil.getSnowflakeNextId());
        reservation.setTopicId(topicId);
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
            HeronTopicReservation winner = reservations.selectOne(QueryBuilder.lambda(HeronTopicReservation.class)
                .eq(HeronTopicReservation::getTopicId, topicId).eq(HeronTopicReservation::getLine, normalizedLine)
                .eq(HeronTopicReservation::getAccountId, accountId).eq(HeronTopicReservation::getAngleHash, angleHash)
                .eq(HeronTopicReservation::getStatus, "ACTIVE").build());
            if (winner == null) throw e;
            return winner;
        }
        return reservation;
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronTopicReservation consume(long reservationId, long projectId, long actor) {
        HeronTopicReservation reservation = require(reservationId);
        if (!"ACTIVE".equals(reservation.getStatus())) {
            throw new HeronBusinessException(409, "topic_reservation_not_active", "认领已消费或释放");
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (reservation.getExpiresAt().isBefore(now)) {
            reservation.setStatus("EXPIRED");
            reservation.setUpdateBy(actor);
            reservation.setUpdateTime(now);
            reservations.updateById(reservation);
            throw new HeronBusinessException(409, "topic_reservation_expired", "认领已过期，请重新认领");
        }
        reservation.setStatus("CONSUMED");
        reservation.setProjectId(projectId);
        reservation.setUpdateBy(actor);
        reservation.setUpdateTime(now);
        reservations.updateById(reservation);
        return reservation;
    }

    @Transactional(rollbackFor = Exception.class)
    public HeronTopicReservation release(long reservationId, long actor) {
        HeronTopicReservation reservation = require(reservationId);
        if (!"ACTIVE".equals(reservation.getStatus())) return reservation;
        reservation.setStatus("RELEASED");
        reservation.setUpdateBy(actor);
        reservation.setUpdateTime(LocalDateTime.now(ZoneOffset.UTC));
        reservations.updateById(reservation);
        return reservation;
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
