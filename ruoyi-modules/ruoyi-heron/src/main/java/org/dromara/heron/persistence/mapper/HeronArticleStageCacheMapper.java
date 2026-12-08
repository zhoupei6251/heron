package org.dromara.heron.persistence.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.heron.domain.HeronArticleStageCache;

/** 阶段产物缓存的基础持久化入口，不承载业务规则。 */
@Mapper
public interface HeronArticleStageCacheMapper extends BaseMapperPlus<HeronArticleStageCache, HeronArticleStageCache> {
}
