package org.dromara.heron.persistence.mapper;

import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronTaskDependency;
import org.dromara.heron.domain.vo.RunEdgeVo;

import java.util.List;

/** 子任务依赖边持久层。 */
public interface HeronTaskDependencyMapper extends BaseMapperPlus<HeronTaskDependency, RunEdgeVo> {

    /** 查询 Run 的全部依赖边。 */
    default List<HeronTaskDependency> selectByRun(long runId) {
        return selectList(QueryBuilder.lambda(HeronTaskDependency.class)
            .eq(HeronTaskDependency::getRunId, runId)
            .build());
    }
}
