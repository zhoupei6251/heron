package org.dromara.heron.persistence.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.heron.domain.HeronPublishAccount;

/** {@link HeronPublishAccount} 的基础持久化入口，不承载发布规则。 */
@Mapper
public interface HeronPublishAccountMapper extends BaseMapperPlus<HeronPublishAccount, HeronPublishAccount> {
}
