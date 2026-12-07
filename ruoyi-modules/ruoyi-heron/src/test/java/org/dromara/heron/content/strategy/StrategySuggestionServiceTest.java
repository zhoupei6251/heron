package org.dromara.heron.content.strategy;

import org.dromara.heron.config.properties.StrategySuggestionProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronStrategySuggestion;
import org.dromara.heron.persistence.mapper.HeronStrategySuggestionMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 建议审批状态机：PENDING 不被消费；批准才记录采纳人/原因/适用账号；开关默认关。 */
@DisplayName("策略建议：审批状态机与消费隔离")
class StrategySuggestionServiceTest {

    private final HeronStrategySuggestionMapper mapper = mock(HeronStrategySuggestionMapper.class);
    private final StrategySuggestionProperties properties = new StrategySuggestionProperties();

    private StrategySuggestionService service() {
        return new StrategySuggestionService(mapper, properties);
    }

    private static StrategySuggestionService.Proposal proposal(String type, String claim) {
        return new StrategySuggestionService.Proposal("news", type, "hookType", "数字反差",
            claim, "{\"observationId\":1}", "model=test · prompt-v1", "acc-1", 7L);
    }

    private static HeronStrategySuggestion row(long id, String status) {
        HeronStrategySuggestion row = new HeronStrategySuggestion();
        row.setId(id);
        row.setStatus(status);
        row.setLine("news");
        row.setSuggestionType(StrategySuggestionService.TYPE_HOOK);
        row.setClaimText("把首句数字提前");
        row.setApplicableAccountId("acc-1");
        return row;
    }

    @Test
    @DisplayName("开关关闭时建议不得落库")
    void disabledSwitchRejectsPropose() {
        properties.setEnabled(false);
        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> service().propose(proposal(StrategySuggestionService.TYPE_HOOK, "把首句数字提前")));
        assertEquals("strategy_suggestion_disabled", error.getCode());
        verify(mapper, never()).insert(any(HeronStrategySuggestion.class));
    }

    @Test
    @DisplayName("开关打开：合法建议以 PENDING 入库")
    void proposePersistsPending() {
        properties.setEnabled(true);
        when(mapper.insert(any(HeronStrategySuggestion.class))).thenReturn(1);

        HeronStrategySuggestion saved = service().propose(
            proposal(StrategySuggestionService.TYPE_HOOK, "把首句数字提前"));

        assertEquals(StrategySuggestionService.STATUS_PENDING, saved.getStatus());
        assertEquals("acc-1", saved.getApplicableAccountId());
        verify(mapper).insert(any(HeronStrategySuggestion.class));
    }

    @Test
    @DisplayName("非法类型/业务线/空内容拒收，不入库")
    void invalidProposalRejected() {
        properties.setEnabled(true);
        assertThrows(HeronBusinessException.class,
            () -> service().propose(new StrategySuggestionService.Proposal("news", "VIDEO", "hook", null,
                "x", null, "rule", null, 7L)));
        assertThrows(HeronBusinessException.class,
            () -> service().propose(new StrategySuggestionService.Proposal("video", "HOOK", null, null,
                "", null, "rule", null, 7L)));
        verify(mapper, never()).insert(any(HeronStrategySuggestion.class));
    }

    @Test
    @DisplayName("未审批与已驳回建议不得进入生产消费清单")
    void consumableExcludesPendingAndRejected() {
        HeronStrategySuggestion pending = row(1L, StrategySuggestionService.STATUS_PENDING);
        HeronStrategySuggestion rejected = row(2L, StrategySuggestionService.STATUS_REJECTED);
        HeronStrategySuggestion approvedGlobal = row(3L, StrategySuggestionService.STATUS_APPROVED);
        approvedGlobal.setApplicableAccountId(null);
        HeronStrategySuggestion approvedAccount = row(4L, StrategySuggestionService.STATUS_APPROVED);
        approvedAccount.setApplicableAccountId("acc-1");
        when(mapper.selectList(any())).thenReturn(List.of(pending, rejected, approvedGlobal, approvedAccount));

        List<HeronStrategySuggestion> consumable = service().consumable("acc-1");

        assertEquals(2, consumable.size());
        assertTrue(consumable.stream().allMatch(s -> StrategySuggestionService.STATUS_APPROVED.equals(s.getStatus())));
        assertEquals(3L, consumable.get(0).getId());
        assertEquals(4L, consumable.get(1).getId());
    }

    @Test
    @DisplayName("批准：记录采纳人、原因与适用账号，状态 APPROVED")
    void approveRecordsActorReasonAndAccount() {
        when(mapper.selectById(1L)).thenReturn(row(1L, StrategySuggestionService.STATUS_PENDING));

        HeronStrategySuggestion approved = service().approve(1L, 9L, "三组 24h 完播领先，人工复核通过", "acc-1");

        assertEquals(StrategySuggestionService.STATUS_APPROVED, approved.getStatus());
        assertEquals(9L, approved.getDecidedBy());
        assertEquals("三组 24h 完播领先，人工复核通过", approved.getDecideReason());
        assertEquals("acc-1", approved.getApplicableAccountId());
        verify(mapper).updateById(any(HeronStrategySuggestion.class));
    }

    @Test
    @DisplayName("驳回：PENDING → REJECTED，记录原因")
    void rejectRecordsReason() {
        when(mapper.selectById(2L)).thenReturn(row(2L, StrategySuggestionService.STATUS_PENDING));

        HeronStrategySuggestion rejected = service().reject(2L, 9L, "样本只有两条，证据不足");

        assertEquals(StrategySuggestionService.STATUS_REJECTED, rejected.getStatus());
        assertEquals(9L, rejected.getDecidedBy());
        verify(mapper).updateById(any(HeronStrategySuggestion.class));
    }

    @Test
    @DisplayName("非 PENDING 不能重复审批；不存在不能审批；缺审批人/原因拒收")
    void stateGuards() {
        when(mapper.selectById(3L)).thenReturn(row(3L, StrategySuggestionService.STATUS_APPROVED));
        HeronBusinessException conflict = assertThrows(HeronBusinessException.class,
            () -> service().approve(3L, 9L, "重复批准", null));
        assertEquals("strategy_suggestion_state_conflict", conflict.getCode());

        when(mapper.selectById(4L)).thenReturn(null);
        assertThrows(HeronBusinessException.class, () -> service().approve(4L, 9L, "原因", null));

        HeronStrategySuggestion pending = row(5L, StrategySuggestionService.STATUS_PENDING);
        when(mapper.selectById(5L)).thenReturn(pending);
        assertThrows(HeronBusinessException.class, () -> service().approve(5L, null, "原因", null));
        assertThrows(HeronBusinessException.class, () -> service().approve(5L, 9L, "  ", null));
    }
}
