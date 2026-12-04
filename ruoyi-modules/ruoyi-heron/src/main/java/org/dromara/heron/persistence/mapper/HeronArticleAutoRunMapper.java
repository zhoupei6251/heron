package org.dromara.heron.persistence.mapper;

import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.heron.domain.HeronArticleAutoRun;
import org.dromara.heron.domain.vo.ArticleAutoRunVo;

/** 自动图文槽位的读写与数据库幂等约束。 */
public interface HeronArticleAutoRunMapper extends BaseMapperPlus<HeronArticleAutoRun, ArticleAutoRunVo> { }
