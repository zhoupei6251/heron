package org.dromara.heron.app.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("DAG Worker 装配条件：dag-enabled 缺省跟随 worker-enabled")
class DagWorkerEnabledConditionTest {

    private static ConditionContext context(String worker, String dag) {
        ConditionContext ctx = mock(ConditionContext.class);
        Environment env = mock(Environment.class);
        when(ctx.getEnvironment()).thenReturn(env);
        when(env.getProperty(DagWorkerEnabledCondition.WORKER_ENABLED, "false")).thenReturn(worker);
        when(env.getProperty(DagWorkerEnabledCondition.DAG_ENABLED)).thenReturn(dag);
        return ctx;
    }

    @Test
    @DisplayName("worker 开 + dag 未配置：跟随 worker，DAG Worker 装配")
    void workerOnDagAbsentAssembles() {
        assertTrue(new DagWorkerEnabledCondition().matches(context("true", null), null));
    }

    @Test
    @DisplayName("worker 开 + dag 显式 true：装配")
    void workerOnDagTrueAssembles() {
        assertTrue(new DagWorkerEnabledCondition().matches(context("true", "true"), null));
    }

    @Test
    @DisplayName("worker 开 + dag 显式 false：不装配")
    void workerOnDagFalseSkips() {
        assertFalse(new DagWorkerEnabledCondition().matches(context("true", "false"), null));
    }

    @Test
    @DisplayName("worker 关：无论 dag 是否配置都不装配")
    void workerOffNeverAssembles() {
        assertFalse(new DagWorkerEnabledCondition().matches(context("false", null), null));
        assertFalse(new DagWorkerEnabledCondition().matches(context("false", "true"), null));
    }
}
