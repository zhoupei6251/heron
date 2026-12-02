package org.dromara.heron.mapper;

import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.heron.domain.HeronReferenceCard;

/** 导演参考卡持久层；现阶段只在内部读卡，无需转换为接口 VO。 */
public interface HeronReferenceCardMapper extends BaseMapperPlus<HeronReferenceCard, HeronReferenceCard> {
}
