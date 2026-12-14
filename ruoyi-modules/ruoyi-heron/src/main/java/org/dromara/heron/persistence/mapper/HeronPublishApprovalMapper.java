package org.dromara.heron.persistence.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.heron.domain.HeronPublishApproval;

/** {@link HeronPublishApproval} 的基础持久化入口。 */
@Mapper
public interface HeronPublishApprovalMapper extends BaseMapperPlus<HeronPublishApproval, HeronPublishApproval> {
}
