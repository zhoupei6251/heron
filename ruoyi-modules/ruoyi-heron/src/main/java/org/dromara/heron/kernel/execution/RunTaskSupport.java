package org.dromara.heron.kernel.execution;

import org.dromara.common.core.utils.MapstructUtils;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.enums.RunTaskStatus;
import org.dromara.heron.domain.vo.RunTaskVo;
import org.dromara.heron.kernel.run.RunProjectAccessRouter;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;

/** 执行任务的权限作用域、业务线判定与视图转换：自 {@link RunTaskServiceImpl} 原样拆出。 */
final class RunTaskSupport {
    private final HeronProductionTaskMapper productions;
    private final RunProjectAccessRouter projectAccess;

    RunTaskSupport(HeronProductionTaskMapper productions, RunProjectAccessRouter projectAccess) {
        this.productions = productions;
        this.projectAccess = projectAccess;
    }

    HeronProductionTask requireRunScope(long runId, String permission) {
        HeronProductionTask run = requireRun(runId);
        projectAccess.require(run.getProjectId(), runType(run), permission);
        return run;
    }

    HeronProductionTask requireRun(long runId) {
        HeronProductionTask run = productions.selectById(runId);
        if (run == null) {
            throw new HeronAccessException();
        }
        return run;
    }

    void requireProject(Long projectId, ProductionBizType type, String permission) {
        projectAccess.require(projectId, type, permission);
    }

    void requireForRetry(HeronProductionTask run) {
        ProductionBizType type = runType(run);
        projectAccess.requireForRetry(run, type, generatePermission(type));
    }

    ProductionBizType runType(long runId) {
        return runType(requireRun(runId));
    }

    static ProductionBizType runType(HeronProductionTask run) {
        try {
            return ProductionBizType.valueOf(run.getBizType());
        } catch (RuntimeException e) {
            throw new HeronBusinessException(409, "run_biz_type_unknown", "未知业务线：" + run.getBizType());
        }
    }

    static String queryPermission(ProductionBizType type) {
        return type == ProductionBizType.article_line ? "heron:articleProject:query" : "heron:project:query";
    }

    static String generatePermission(ProductionBizType type) {
        return type == ProductionBizType.article_line ? "heron:articleProject:generate" : "heron:project:generate";
    }

    static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    static RunTaskVo toVo(HeronRunTask task) {
        RunTaskVo vo = MapstructUtils.convert(task, RunTaskVo.class);
        vo.setRetryable(retryable(task));
        return vo;
    }

    static Boolean retryable(HeronRunTask task) {
        if (task == null) {
            return false;
        }
        boolean state = RunTaskStatus.failed.name().equals(task.getStatus())
            || RunTaskStatus.cancelled.name().equals(task.getStatus())
            || RunTaskStatus.retry_wait.name().equals(task.getStatus());
        boolean attemptsLeft = task.getAttemptCount() != null
            && task.getMaxAttempts() != null
            && task.getAttemptCount() < task.getMaxAttempts();
        boolean known = !"external_outcome_unknown".equals(task.getErrorCode());
        return state && attemptsLeft && known;
    }
}
