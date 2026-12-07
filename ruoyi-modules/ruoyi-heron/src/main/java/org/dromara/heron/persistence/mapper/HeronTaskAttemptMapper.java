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

    /**
     * 按租约令牌定位本次尝试。
     *
     * <p>只按“最新一次”写回会在租约失效后误伤新 Worker 的 Attempt：旧 Worker 迟到时，
     * 最新尝试已经属于别人。终结必须同时匹配 taskId 与 leaseToken。
     */
    default HeronTaskAttempt byLease(long taskId, String leaseToken) {
        if (leaseToken == null || leaseToken.isBlank()) {
            return null;
        }
        return selectOne(QueryBuilder.lambda(HeronTaskAttempt.class)
            .eq(HeronTaskAttempt::getTaskId, taskId)
            .eq(HeronTaskAttempt::getLeaseToken, leaseToken)
            .orderByDesc(HeronTaskAttempt::getAttemptNo)
            .last("LIMIT 1")
            .build());
    }
}
