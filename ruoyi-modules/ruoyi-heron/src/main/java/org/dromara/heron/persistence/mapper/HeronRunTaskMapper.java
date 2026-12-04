package org.dromara.heron.persistence.mapper;

import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronRunTask;
import org.dromara.heron.domain.vo.RunTaskVo;

import java.util.List;

/** Run 子任务持久层。 */
public interface HeronRunTaskMapper extends BaseMapperPlus<HeronRunTask, RunTaskVo> {

    /** 按 Run 与节点键查任务。 */
    default HeronRunTask byRunNode(long runId, String nodeKey) {
        return selectOne(QueryBuilder.lambda(HeronRunTask.class)
            .eq(HeronRunTask::getRunId, runId)
            .eq(HeronRunTask::getNodeKey, nodeKey)
            .build());
    }

    /** 查询 Run 的全部子任务。 */
    default List<HeronRunTask> selectByRun(long runId) {
        return selectList(QueryBuilder.lambda(HeronRunTask.class)
            .eq(HeronRunTask::getRunId, runId)
            .orderByAsc(HeronRunTask::getPriority, HeronRunTask::getId)
            .build());
    }

    /** 锁定子任务行。 */
    default HeronRunTask lockById(long taskId) {
        return selectOne(QueryBuilder.lambda(HeronRunTask.class)
            .eq(HeronRunTask::getId, taskId)
            .last("FOR UPDATE")
            .build());
    }
}
