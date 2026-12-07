package org.dromara.heron.content.topic;

import org.dromara.common.mybatis.core.mapper.LambdaCrudChainWrapper;
import org.dromara.heron.config.properties.TopicEngineProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronTopicDecision;
import org.dromara.heron.domain.HeronTopicReservation;
import org.dromara.heron.persistence.mapper.HeronTopicDecisionMapper;
import org.dromara.heron.persistence.mapper.HeronTopicMapper;
import org.dromara.heron.persistence.mapper.HeronTopicReservationMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 认领消费幂等与冲突：同 projectId 重试幂等返回；换 projectId 第二次必须冲突。
 * 纯 Mockito，不连数据库。
 */
class TopicReservationServiceTest {

    private HeronTopicMapper topics;
    private HeronTopicReservationMapper reservations;
    private HeronTopicDecisionMapper decisions;
    private TopicEngineProperties policy;

    @BeforeEach
    void setUp() {
        topics = mock(HeronTopicMapper.class);
        reservations = mock(HeronTopicReservationMapper.class);
        decisions = mock(HeronTopicDecisionMapper.class);
        policy = mock(TopicEngineProperties.class);
        when(policy.getReservationMinutes()).thenReturn(30);
    }

    private TopicReservationService service() {
        return new TopicReservationService(topics, reservations, decisions, policy);
    }

    private HeronTopicReservation consumedReservation(long reservationId, long projectId) {
        HeronTopicReservation reservation = new HeronTopicReservation();
        reservation.setId(reservationId);
        reservation.setTopicId(2001L);
        reservation.setDecisionId(1001L);
        reservation.setLine("ARTICLE");
        reservation.setAccountId("tech");
        reservation.setStatus("CONSUMED");
        reservation.setProjectId(projectId);
        reservation.setExpiresAt(LocalDateTime.now(ZoneOffset.UTC).plusMinutes(30));
        return reservation;
    }

    @Test
    @DisplayName("同项目重试消费幂等；换项目必须冲突")
    void consumeIsIdempotentForSameProjectAndConflictsForOtherProject() {
        HeronTopicReservation reservation = consumedReservation(5001L, 100L);
        when(reservations.selectById(5001L)).thenReturn(reservation);

        var chain = mock(LambdaCrudChainWrapper.class);
        when(chain.set(any(), any())).thenReturn(chain);
        when(chain.eq(any(), any())).thenReturn(chain);
        when(chain.gt(any(), any())).thenReturn(chain);
        when(chain.updateCount()).thenReturn(0);
        when(reservations.lambda()).thenReturn(chain);

        TopicReservationService service = service();
        assertSame(reservation, service.consume(5001L, 100L, 1L));
        assertSame(reservation, service.consume(5001L, 100L, 1L));

        HeronBusinessException conflict = assertThrows(HeronBusinessException.class,
            () -> service.consume(5001L, 200L, 1L));
        assertEquals("topic_reservation_not_active", conflict.getCode());
    }

    @Test
    @DisplayName("非 ELIGIBLE 决策不能认领")
    void claimDecisionRejectsNonEligible() {
        HeronTopicDecision decision = new HeronTopicDecision();
        decision.setId(1001L);
        decision.setDecision("REJECTED");
        when(decisions.selectById(1001L)).thenReturn(decision);

        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> service().claimDecision(1001L, 1L));
        assertEquals("topic_decision_not_eligible", ex.getCode());
    }
}
