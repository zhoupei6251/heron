package org.dromara.heron.studio.production;

import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;

/**
 * 生产执行器关闭时的启动期显式告警。
 *
 * <p>{@code heron.production.worker-enabled=false} 时 legacy {@link ProductionRunner} 与
 * {@link DagRunWorker} 都不装配，队列里的待执行 Run 会静默空转；本 Runner 在启动后按真实
 * 查询统计待执行数量，并打出可检索的 WARN，不允许无声跳过。
 *
 * <p>本 Bean 不受 worker/dag 开关条件约束，无论执行器是否开启都随容器装配，否则关闭状态下
 * 连告警本身都不会出现。
 */
@Slf4j
public class ProductionExecutorStatusReporter implements ApplicationRunner {

    private final HeronProductionProperties properties;
    private final HeronProductionTaskMapper taskMapper;
    private long pendingCount;
    private boolean disabled;
    private boolean countQueryFailed;

    public ProductionExecutorStatusReporter(HeronProductionProperties properties,
                                             HeronProductionTaskMapper taskMapper) {
        this.properties = properties;
        this.taskMapper = taskMapper;
    }

    @Override
    public void run(ApplicationArguments args) {
        report();
    }

    /**
     * 生成并落日志启动期告警；执行器开启时不告警。待执行数量尽力查询，查询失败不阻断启动。
     *
     * @return 告警文本；执行器开启返回 null
     */
    String report() {
        this.disabled = !properties.isWorkerEnabled();
        if (!disabled) {
            return null;
        }
        this.pendingCount = 0;
        this.countQueryFailed = false;
        String message;
        try {
            this.pendingCount = taskMapper.countPending();
            message = "生产执行器已关闭，" + pendingCount
                + " 条待执行 Run 不会推进：worker-enabled=false，legacy Runner 与 DAG Worker 均未装配，"
                + "队列不会被轮询；如需推进任务请开启 heron.production.worker-enabled。";
        } catch (RuntimeException e) {
            this.countQueryFailed = true;
            message = "生产执行器已关闭，待执行 Run 不会推进；待执行数量查询失败：" + e.toString()
                + "。请检查任务表只读查询是否可用，或显式开启 heron.production.worker-enabled。";
        }
        log.warn(message);
        return message;
    }

    /** @return 本次启动是否判定执行器关闭 */
    boolean isDisabled() {
        return disabled;
    }

    /** @return 关闭时刻真实查询到的待执行 Run 数；未关闭或查询失败返回 0 */
    long pendingCount() {
        return pendingCount;
    }

    /** @return 待执行数量查询是否失败（失败不阻断启动） */
    boolean isCountQueryFailed() {
        return countQueryFailed;
    }
}
