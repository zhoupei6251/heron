package org.dromara.heron.persistence.mapper;

import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.enums.ProductionStatus;
import org.dromara.heron.domain.vo.ProductionTaskVo;

import java.time.LocalDateTime;
import java.util.List;

public interface HeronProductionTaskMapper extends BaseMapperPlus<HeronProductionTask, ProductionTaskVo> {

    default HeronProductionTask lockById(long taskId) {
        return selectOne(QueryBuilder.lambda(HeronProductionTask.class)
            .eq(HeronProductionTask::getId, taskId)
            .last("FOR UPDATE")
            .build());
    }

    default HeronProductionTask selectByRequest(long actorId, ProductionBizType bizType,
                                                long bizId, String requestKey) {
        return selectOne(QueryBuilder.lambda(HeronProductionTask.class)
            .eq(HeronProductionTask::getActorId, actorId)
            .eq(HeronProductionTask::getBizType, bizType.name())
            .eq(HeronProductionTask::getBizId, bizId)
            .eq(HeronProductionTask::getRequestKey, requestKey)
            .build());
    }

    default HeronProductionTask selectQueuedHead(ProductionBizType bizType) {
        return selectOne(QueryBuilder.lambda(HeronProductionTask.class)
            .eq(HeronProductionTask::getBizType, bizType.name())
            .eq(HeronProductionTask::getStatus, ProductionStatus.queued.name())
            .orderByAsc(HeronProductionTask::getCreateTime, HeronProductionTask::getId)
            .last("LIMIT 1")
            .build());
    }

    default long countExecuting(ProductionBizType bizType) {
        return lambda()
            .eq(HeronProductionTask::getBizType, bizType.name())
            .in(HeronProductionTask::getStatus,
                ProductionStatus.running.name(),
                ProductionStatus.cancelling.name())
            .count();
    }

    /** 全部待执行 Run：排队、执行中、取消中；终态（succeeded/failed/cancelled）不计入。 */
    default long countPending() {
        return lambda()
            .in(HeronProductionTask::getStatus,
                ProductionStatus.queued.name(),
                ProductionStatus.running.name(),
                ProductionStatus.cancelling.name())
            .count();
    }

    /** 项目内已用的最大 Run 序号；无 Run 时返回 0。 */
    default int maxRunNo(long projectId) {
        HeronProductionTask last = selectOne(QueryBuilder.lambda(HeronProductionTask.class)
            .eq(HeronProductionTask::getProjectId, projectId)
            .isNotNull(HeronProductionTask::getRunNo)
            .orderByDesc(HeronProductionTask::getRunNo)
            .last("LIMIT 1")
            .build());
        return last == null || last.getRunNo() == null ? 0 : last.getRunNo();
    }

    /** 项目的历史 Run，按创建时间倒序。 */
    default List<HeronProductionTask> selectByProject(long projectId) {
        return selectList(QueryBuilder.lambda(HeronProductionTask.class)
            .eq(HeronProductionTask::getProjectId, projectId)
            .orderByDesc(HeronProductionTask::getCreateTime, HeronProductionTask::getId)
            .build());
    }

    default List<HeronProductionTask> selectExpiredRunning(LocalDateTime now, int limit) {
        return selectList(QueryBuilder.lambda(HeronProductionTask.class)
            .eq(HeronProductionTask::getStatus, ProductionStatus.running.name())
            .lt(HeronProductionTask::getLeaseUntil, now)
            .orderByAsc(HeronProductionTask::getLeaseUntil)
            .last("LIMIT " + limit)
            .build());
    }

    default List<HeronProductionTask> selectExpiredCancelling(LocalDateTime now, int limit) {
        return selectList(QueryBuilder.lambda(HeronProductionTask.class)
            .eq(HeronProductionTask::getStatus, ProductionStatus.cancelling.name())
            .lt(HeronProductionTask::getLeaseUntil, now)
            .orderByAsc(HeronProductionTask::getLeaseUntil)
            .last("LIMIT " + limit)
            .build());
    }
}
