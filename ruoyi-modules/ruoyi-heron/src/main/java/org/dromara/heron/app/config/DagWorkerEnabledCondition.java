package org.dromara.heron.app.config;

import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * {@link org.dromara.heron.studio.production.DagRunWorker} 装配条件。
 *
 * <p>口径与 {@link org.dromara.heron.config.properties.HeronProductionProperties#isDagEnabled()}
 * 一致：
 * <ul>
 *   <li>{@code heron.production.worker-enabled=false}：不装配；</li>
 *   <li>{@code worker-enabled=true} 且 {@code dag-enabled} 未显式配置：跟随 worker-enabled，装配；</li>
 *   <li>{@code dag-enabled} 显式配置：以显式值为准。</li>
 * </ul>
 * 不能用 {@code @ConditionalOnProperty} 表达「缺省跟随另一个开关」，故单独实现条件。
 */
public class DagWorkerEnabledCondition implements Condition {

    static final String WORKER_ENABLED = "heron.production.worker-enabled";
    static final String DAG_ENABLED = "heron.production.dag-enabled";

    @Override
    public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
        Environment env = context.getEnvironment();
        boolean workerOn = Boolean.parseBoolean(env.getProperty(WORKER_ENABLED, "false"));
        if (!workerOn) {
            return false;
        }
        String dag = env.getProperty(DAG_ENABLED);
        return dag == null || dag.isBlank() || Boolean.parseBoolean(dag);
    }
}
