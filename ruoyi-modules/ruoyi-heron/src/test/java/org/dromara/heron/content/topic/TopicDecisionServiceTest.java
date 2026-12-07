package org.dromara.heron.content.topic;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronTopicDecision;
import org.dromara.heron.domain.HeronTopicSnapshot;
import org.dromara.heron.domain.HeronTopicSnapshotItem;
import org.dromara.heron.persistence.mapper.HeronTopicDecisionMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSnapshotItemMapper;
import org.dromara.heron.persistence.mapper.HeronTopicSnapshotMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Decision 路由自洽校验：产品线硬门、来源类型 ↔ routeKey 必须与冻结快照一致；
 * 不能只改一行 line 就把被另一条线否决的主题放行。纯 Mockito，不连数据库。
 */
class TopicDecisionServiceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private HeronTopicSnapshotMapper snapshots;
    private HeronTopicSnapshotItemMapper items;
    private HeronTopicDecisionMapper decisions;

    @BeforeEach
    void setUp() {
        snapshots = mock(HeronTopicSnapshotMapper.class);
        items = mock(HeronTopicSnapshotItemMapper.class);
        decisions = mock(HeronTopicDecisionMapper.class);
    }

    private TopicDecisionService service() {
        return new TopicDecisionService(snapshots, items, decisions);
    }

    private static HeronTopicSnapshot snapshot() {
        HeronTopicSnapshot row = new HeronTopicSnapshot();
        row.setId(10L);
        row.setSnapshotHash("snapshot-hash");
        row.setInputJson("{}");
        row.setStrategyVersion("topic-v3");
        return row;
    }

    private static HeronTopicSnapshotItem item(String itemDecision, String rejectCode, String sourceType,
                                               ObjectNode lines) {
        HeronTopicSnapshotItem item = new HeronTopicSnapshotItem();
        item.setId(1L);
        item.setSnapshotId(10L);
        item.setTopicId(5L);
        item.setDecision(itemDecision);
        item.setRejectCode(rejectCode);
        item.setScore(new BigDecimal("0.60"));
        ObjectNode explanation = JSON.createObjectNode();
        explanation.put("sourceType", sourceType);
        explanation.put("accountProfileVersion", "account-fit-v3");
        if (lines != null) explanation.set("lines", lines);
        item.setScoreExplanation(explanation.toString());
        return item;
    }

    private static ObjectNode lines(ObjectNode article, ObjectNode video) {
        ObjectNode root = JSON.createObjectNode();
        root.set("ARTICLE", article);
        root.set("VIDEO", video);
        return root;
    }

    private static ObjectNode line(boolean gatePassed, String rejectCode) {
        ObjectNode node = JSON.createObjectNode();
        node.put("gatePassed", gatePassed);
        node.put("rejectCode", rejectCode == null ? "" : rejectCode);
        return node;
    }

    private void stubSnapshot(HeronTopicSnapshotItem item) {
        when(snapshots.selectById(10L)).thenReturn(snapshot());
        when(items.selectById(1L)).thenReturn(item);
        when(decisions.selectOne(any())).thenReturn(null);
        when(decisions.insert(any(HeronTopicDecision.class))).thenReturn(1);
    }

    @Test
    void legalArticleDecisionIsEligibleAndFreezesRouteKey() {
        stubSnapshot(item("ARTICLE", null, "NEWS",
            lines(line(true, ""), line(false, "TOPIC_VIDEO_NO_VISUAL"))));

        HeronTopicDecision decision = service().decide(10L, 1L, "ARTICLE", "demo-account", "角度", 1L);

        assertEquals("ELIGIBLE", decision.getDecision());
        assertTrue(decision.getReasonJson().contains("article_v3:article"));
        assertTrue(decision.getReasonJson().contains("\"sourceType\":\"NEWS\""));
        assertTrue(decision.getReasonJson().contains("account-fit-v3"));
    }

    @Test
    void videoDecisionRejectedWhenVideoLineGateFailed() {
        stubSnapshot(item("ARTICLE", null, "NEWS",
            lines(line(true, ""), line(false, "TOPIC_VIDEO_NO_VISUAL"))));

        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> service().decide(10L, 1L, "VIDEO", "demo-account", "角度", 1L));
        assertEquals("topic_decision_line_gate_failed", ex.getCode());
        verify(decisions, never()).insert(any(HeronTopicDecision.class));
    }

    @Test
    void videoDecisionRejectedWhenSourceTypeHasNoVibeRoute() {
        stubSnapshot(item("VIDEO", null, "UNKNOWN",
            lines(line(true, ""), line(true, ""))));

        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> service().decide(10L, 1L, "VIDEO", "demo-account", "角度", 1L));
        assertEquals("topic_decision_route_mismatch", ex.getCode());
        verify(decisions, never()).insert(any(HeronTopicDecision.class));
    }

    @Test
    void legacySnapshotWithoutLinesBlockStillTakesExistingArticlePath() {
        // 旧格式快照解释里没有 lines 块：保持既有合法路径行为，不新增阻断。
        stubSnapshot(item("ARTICLE", null, "NEWS", null));

        HeronTopicDecision decision = service().decide(10L, 1L, "ARTICLE", "demo-account", "角度", 1L);
        assertEquals("ELIGIBLE", decision.getDecision());
    }

    @Test
    void invalidAccountIdRejected() {
        stubSnapshot(item("ARTICLE", null, "NEWS",
            lines(line(true, ""), line(false, "TOPIC_VIDEO_NO_VISUAL"))));

        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> service().decide(10L, 1L, "ARTICLE", "Invalid Account!", "角度", 1L));
        assertEquals("topic_decision_account", ex.getCode());
        verify(decisions, never()).insert(any(HeronTopicDecision.class));
    }

    @Test
    void decisionRowPersistsRouteIdentityColumns() {
        stubSnapshot(item("ARTICLE", null, "NEWS",
            lines(line(true, ""), line(false, "TOPIC_VIDEO_NO_VISUAL"))));

        service().decide(10L, 1L, "ARTICLE", "demo-account", "角度", 1L);

        ArgumentCaptor<HeronTopicDecision> captor = ArgumentCaptor.forClass(HeronTopicDecision.class);
        verify(decisions).insert(captor.capture());
        HeronTopicDecision inserted = captor.getValue();
        assertEquals("article_v3:article", inserted.getRouteKey());
        assertEquals("NEWS", inserted.getSourceType());
        assertEquals("account-fit-v3", inserted.getAccountProfileVersion());
    }

    @Test
    void invalidAccountProfileVersionRejected() {
        HeronTopicSnapshotItem bad = item("ARTICLE", null, "NEWS",
            lines(line(true, ""), line(false, "TOPIC_VIDEO_NO_VISUAL")));
        ObjectNode explanation = JSON.createObjectNode();
        explanation.put("sourceType", "NEWS");
        explanation.put("accountProfileVersion", "bad version!");
        explanation.set("lines", lines(line(true, ""), line(false, "TOPIC_VIDEO_NO_VISUAL")));
        bad.setScoreExplanation(explanation.toString());
        stubSnapshot(bad);

        HeronBusinessException ex = assertThrows(HeronBusinessException.class,
            () -> service().decide(10L, 1L, "ARTICLE", "demo-account", "角度", 1L));
        assertEquals("topic_decision_profile_version", ex.getCode());
        verify(decisions, never()).insert(any(HeronTopicDecision.class));
    }

    @Test
    void duplicateRequestReturnsExistingDecisionWithoutInsert() {
        stubSnapshot(item("ARTICLE", null, "NEWS",
            lines(line(true, ""), line(false, "TOPIC_VIDEO_NO_VISUAL"))));
        HeronTopicDecision existing = new HeronTopicDecision();
        existing.setId(99L);
        existing.setDecision("ELIGIBLE");
        when(decisions.selectOne(any())).thenReturn(existing);

        HeronTopicDecision decision = service().decide(10L, 1L, "ARTICLE", "demo-account", "角度", 1L);
        assertSame(existing, decision);
        verify(decisions, never()).insert(any(HeronTopicDecision.class));
    }
}
