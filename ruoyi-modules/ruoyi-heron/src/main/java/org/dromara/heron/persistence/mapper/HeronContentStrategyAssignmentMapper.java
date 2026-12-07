package org.dromara.heron.persistence.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.heron.domain.HeronContentStrategyAssignment;

/** {@link HeronContentStrategyAssignment} 的基础持久化入口，不承载业务规则。 */
@Mapper
public interface HeronContentStrategyAssignmentMapper
    extends BaseMapperPlus<HeronContentStrategyAssignment, HeronContentStrategyAssignment> {
}
