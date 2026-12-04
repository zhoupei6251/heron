package org.dromara.heron.persistence.mapper;

import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronTaskAttempt;
import org.dromara.heron.domain.vo.RunTaskAttemptVo;

import java.util.List;

/** 子任务尝试历史持久层。 */
public interface HeronTaskAttemptMapper extends BaseMapperPlus<HeronTaskAttempt, RunTaskAttemptVo> {

    /** 查询某任务的全部尝试，按序号倒序。 */
    default List<HeronTaskAttempt> selectByTask(long taskId) {
        return selectList(QueryBuilder.lambda(HeronTaskAttempt.class)
            .eq(HeronTaskAttempt::getTaskId, taskId)
            .orderByDesc(HeronTaskAttempt::getAttemptNo)
            .build());
    }

    /** 查询某任务最新一次尝试。 */
    default HeronTaskAttempt latest(long taskId) {
        return selectOne(QueryBuilder.lambda(HeronTaskAttempt.class)
            .eq(HeronTaskAttempt::getTaskId, taskId)
            .orderByDesc(HeronTaskAttempt::getAttemptNo)
            .last("LIMIT 1")
            .build());
    }
}
