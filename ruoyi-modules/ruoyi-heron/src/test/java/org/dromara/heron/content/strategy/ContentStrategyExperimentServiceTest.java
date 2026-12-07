package org.dromara.heron.content.strategy;

import org.dromara.heron.config.properties.StrategyExperimentProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronContentStrategyAssignment;
import org.dromara.heron.domain.HeronContentStrategyExperiment;
import org.dromara.heron.persistence.mapper.HeronContentStrategyAssignmentMapper;
import org.dromara.heron.persistence.mapper.HeronContentStrategyExperimentMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 策略实验：确定性分配落库、单变量/单实验守卫、发布后冻结、读侧隔离与开关等价性。
 */
@DisplayName("内容策略实验：生命周期、分配落库与冻结隔离")
class ContentStrategyExperimentServiceTest {

    private final HeronContentStrategyExperimentMapper experimentMapper = mock(HeronContentStrategyExperimentMapper.class);
    private final HeronContentStrategyAssignmentMapper assignmentMapper = mock(HeronContentStrategyAssignmentMapper.class);
    private final StrategyExperimentProperties properties = new StrategyExperimentProperties();

    private ContentStrategyExperimentService service() {
        return new ContentStrategyExperimentService(experimentMapper, assignmentMapper, properties);
    }

    private static ContentStrategyExperimentService.Proposal proposal() {
        return new ContentStrategyExperimentService.Proposal("开场数字对比", "article",
            Map.of("hookType", "数字反差"), "fact", 30, "24h", 7L);
    }

    private static HeronContentStrategyExperiment experiment(long id, String status) {
        HeronContentStrategyExperiment row = new HeronContentStrategyExperiment();
        row.setId(id);
        row.setStatus(status);
        row.setLine("article");
        row.setVariableKey("hookType");
        row.setVariableValue("数字反差");
        row.setControlValue("fact");
        row.setExperimentVersion(1);
        row.setSampleThreshold(30);
        row.setObservationWindow("24h");
        return row;
    }

    private static HeronContentStrategyAssignment assignment(long id, long experimentId, int version, String account,
                                                             String arm) {
        HeronContentStrategyAssignment row = new HeronContentStrategyAssignment();
        row.setId(id);
        row.setExperimentId(experimentId);
        row.setExperimentVersion(version);
        row.setAccountId(account);
        row.setArm(arm);
        row.setAssignmentKey("seed-" + experimentId + ":" + version + ":" + account);
        return row;
    }

    /** 走完 批准 → 启动，返回 RUNNING 实验行。 */
    private HeronContentStrategyExperiment approvedRunning(long id) {
        HeronContentStrategyExperiment row = experiment(id, ContentStrategyExperimentService.STATUS_DRAFT);
        when(experimentMapper.selectById(id)).thenReturn(row);
        service().approve(id, 9L, "三组 24h 完播领先，人工复核通过");
        service().start(id, 9L);
        return row;
    }

    @Test
    @DisplayName("分配确定性：同账号同实验同版本多次分配同一 arm；不同账号各自稳定")
    void assignmentIsDeterministicAndPersisted() {
        properties.setEnabled(true);
        approvedRunning(100L);
        when(assignmentMapper.selectOne(any())).thenReturn(null);
        when(assignmentMapper.insert(any(HeronContentStrategyAssignment.class))).thenReturn(1);

        HeronContentStrategyAssignment first = service().assign(100L, "acc-alpha");
        when(assignmentMapper.selectOne(any())).thenReturn(first);
        HeronContentStrategyAssignment second = service().assign(100L, "acc-alpha");
        HeronContentStrategyAssignment third = service().assign(100L, "acc-beta");

        assertEquals(first.getArm(), second.getArm());
        assertEquals(100L, first.getExperimentId());
        assertEquals(1, first.getExperimentVersion());
        // 同账号重复分配命中库行，不产生第二条插入。
        verify(assignmentMapper, org.mockito.Mockito.times(1)).insert(any(HeronContentStrategyAssignment.class));
        assertTrue(List.of(ContentStrategyExperimentService.ARM_CONTROL,
            ContentStrategyExperimentService.ARM_TREATMENT).contains(third.getArm()));
    }

    @Test
    @DisplayName("分配落库后以库为准：重复分配回读已有行，不重算覆盖")
    void assignmentReadFromDatabaseOnRepeat() {
        properties.setEnabled(true);
        approvedRunning(101L);
        HeronContentStrategyAssignment existing = assignment(7L, 101L, 1, "acc-alpha",
            ContentStrategyExperimentService.ARM_TREATMENT);
        when(assignmentMapper.selectOne(any())).thenReturn(existing);

        HeronContentStrategyAssignment resolved = service().assign(101L, "acc-alpha");

        assertEquals(7L, resolved.getId());
        verify(assignmentMapper, never()).insert(any(HeronContentStrategyAssignment.class));
    }

    @Test
    @DisplayName("每账号单实验：账号已参与另一个 RUNNING 实验时，分配第二个被拒")
    void accountCannotJoinTwoRunningExperiments() {
        properties.setEnabled(true);
        // 实验 A 已在跑，acc-1 已分配给 A。
        HeronContentStrategyExperiment experimentA = experiment(200L, ContentStrategyExperimentService.STATUS_RUNNING);
        when(experimentMapper.selectById(200L)).thenReturn(experimentA);
        when(assignmentMapper.selectList(any())).thenReturn(
            List.of(assignment(9L, 200L, 1, "acc-1", ContentStrategyExperimentService.ARM_CONTROL)));
        // 实验 B 也已批准启动。
        when(experimentMapper.selectById(201L)).thenReturn(
            experiment(201L, ContentStrategyExperimentService.STATUS_RUNNING));

        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> service().assign(201L, "acc-1"));
        assertEquals("content_strategy_experiment_account_busy", error.getCode());
        verify(assignmentMapper, never()).insert(any(HeronContentStrategyAssignment.class));
    }

    @Test
    @DisplayName("单变量：配置两个变量直接拒绝，不入库")
    void singleVariableOnly() {
        properties.setEnabled(true);
        ContentStrategyExperimentService.Proposal twoVariables = new ContentStrategyExperimentService.Proposal(
            "双变量", "article", Map.of("hookType", "数字反差", "beatDensity", "高密"),
            "fact", 30, "24h", 7L);

        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> service().create(twoVariables, 7L));
        assertEquals("content_strategy_experiment_single_variable", error.getCode());
        verify(experimentMapper, never()).insert(any(HeronContentStrategyExperiment.class));
    }

    @Test
    @DisplayName("冻结前可改变量；已有发布回执后改变量/改分配一律拒绝")
    void frozenAfterPublicationRejectsRewrite() {
        properties.setEnabled(true);
        approvedRunning(300L);
        HeronContentStrategyAssignment bound = assignment(12L, 300L, 1, "acc-9",
            ContentStrategyExperimentService.ARM_TREATMENT);
        when(assignmentMapper.selectById(12L)).thenReturn(bound);
        when(assignmentMapper.selectList(any())).thenReturn(List.of(bound));

        // 先绑定发布回执。
        service().bindPublication(12L, "receipt:article-123456");
        assertEquals("receipt:article-123456", bound.getPublicationRef());

        HeronBusinessException changeVariable = assertThrows(HeronBusinessException.class,
            () -> service().changeVariables(300L, proposal(), 9L));
        assertEquals("content_strategy_experiment_frozen", changeVariable.getCode());

        HeronBusinessException reassign = assertThrows(HeronBusinessException.class,
            () -> service().reassign(12L, "acc-10"));
        assertEquals("content_strategy_experiment_frozen", reassign.getCode());
    }

    @Test
    @DisplayName("冻结前：未绑定回执时改变量允许，版本号递增")
    void variablesEditableBeforeFreeze() {
        properties.setEnabled(true);
        HeronContentStrategyExperiment draft = experiment(301L, ContentStrategyExperimentService.STATUS_APPROVED);
        when(experimentMapper.selectById(301L)).thenReturn(draft);
        when(assignmentMapper.selectList(any())).thenReturn(List.of());

        HeronContentStrategyExperiment updated = service().changeVariables(301L, proposal(), 9L);

        assertEquals(2, updated.getExperimentVersion());
        verify(experimentMapper).updateById(any(HeronContentStrategyExperiment.class));
    }

    @Test
    @DisplayName("回执关联：分配行携带 experimentId/assignmentId/version，绑定引用可追溯")
    void receiptCarriesExperimentIdentity() {
        properties.setEnabled(true);
        approvedRunning(302L);
        when(assignmentMapper.selectOne(any())).thenReturn(null);
        when(assignmentMapper.insert(any(HeronContentStrategyAssignment.class))).thenReturn(1);
        HeronContentStrategyAssignment row = service().assign(302L, "acc-7");
        when(assignmentMapper.selectById(row.getId())).thenReturn(row);

        service().bindPublication(row.getId(), "bundle:artifact-88");

        assertEquals(302L, row.getExperimentId());
        assertEquals(1, row.getExperimentVersion());
        assertEquals("bundle:artifact-88", row.getPublicationRef());
    }

    @Test
    @DisplayName("开关关闭：不产生分配，Prompt 与旧行为逐字相同")
    void disabledSwitchKeepsPromptIdentical() {
        properties.setEnabled(false);
        String basePrompt = "你是头条图文编辑。\n\n---\n\n## 写作风格\n事实优先。";

        HeronBusinessException error = assertThrows(HeronBusinessException.class,
            () -> service().assign(400L, "acc-1"));
        assertEquals("content_strategy_experiment_disabled", error.getCode());
        verify(assignmentMapper, never()).insert(any(HeronContentStrategyAssignment.class));

        String resolved = service().promptWithExperiment(basePrompt, "acc-1");
        assertEquals(basePrompt, resolved);
        assertNull(service().resolveVariable("acc-1"));
    }

    @Test
    @DisplayName("隔离：未分配账号读到 null（沿用对照值/主策略默认）；实验组读到实验值，对照组读到对照值")
    void readSideIsolatedByAccount() {
        properties.setEnabled(true);
        approvedRunning(401L);
        HeronContentStrategyAssignment treatment = assignment(21L, 401L, 1, "acc-t",
            ContentStrategyExperimentService.ARM_TREATMENT);
        HeronContentStrategyAssignment control = assignment(22L, 401L, 1, "acc-c",
            ContentStrategyExperimentService.ARM_CONTROL);
        when(assignmentMapper.selectList(any())).thenReturn(List.of(treatment, control));
        when(experimentMapper.selectById(401L)).thenReturn(experiment(401L,
            ContentStrategyExperimentService.STATUS_RUNNING));

        ContentStrategyExperimentService.ResolvedVariable t = service().resolveVariable("acc-t");
        assertEquals("数字反差", t.effectiveValue());
        assertEquals(ContentStrategyExperimentService.ARM_TREATMENT, t.arm());

        ContentStrategyExperimentService.ResolvedVariable c = service().resolveVariable("acc-c");
        assertEquals("fact", c.effectiveValue());
        assertEquals(ContentStrategyExperimentService.ARM_CONTROL, c.arm());

        when(assignmentMapper.selectList(any())).thenReturn(List.of());
        assertNull(service().resolveVariable("acc-unknown"));
    }

    @Test
    @DisplayName("状态机：未批准不能启动；批准记录批准人与原因")
    void approvalGuardsStart() {
        properties.setEnabled(true);
        HeronContentStrategyExperiment draft = experiment(500L, ContentStrategyExperimentService.STATUS_DRAFT);
        when(experimentMapper.selectById(500L)).thenReturn(draft);

        HeronBusinessException notApproved = assertThrows(HeronBusinessException.class,
            () -> service().start(500L, 9L));
        assertEquals("content_strategy_experiment_state_conflict", notApproved.getCode());

        service().approve(500L, 9L, "复核通过，小流量观察");
        assertEquals(9L, draft.getApprovedBy());
        assertEquals("复核通过，小流量观察", draft.getApproveReason());
    }

    @Test
    @DisplayName("非法业务线/窗口/阈值拒收，不入库")
    void invalidProposalRejected() {
        properties.setEnabled(true);
        assertThrows(HeronBusinessException.class, () -> service().create(
            new ContentStrategyExperimentService.Proposal("坏线", "video", Map.of("hookType", "x"),
                "fact", 30, "24h", 7L), 7L));
        assertThrows(HeronBusinessException.class, () -> service().create(
            new ContentStrategyExperimentService.Proposal("坏窗口", "article", Map.of("hookType", "x"),
                "fact", 30, "1h", 7L), 7L));
        assertThrows(HeronBusinessException.class, () -> service().create(
            new ContentStrategyExperimentService.Proposal("坏阈值", "article", Map.of("hookType", "x"),
                "fact", 0, "24h", 7L), 7L));
        verify(experimentMapper, never()).insert(any(HeronContentStrategyExperiment.class));
    }
}
