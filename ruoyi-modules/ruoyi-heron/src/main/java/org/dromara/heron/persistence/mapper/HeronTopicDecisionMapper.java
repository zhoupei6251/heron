package org.dromara.heron.persistence.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.heron.domain.HeronTopicDecision;

/** 选题决策 Mapper；决策只插入，不提供原地改写入口。 */
@Mapper
public interface HeronTopicDecisionMapper extends BaseMapperPlus<HeronTopicDecision, HeronTopicDecision> {
}
