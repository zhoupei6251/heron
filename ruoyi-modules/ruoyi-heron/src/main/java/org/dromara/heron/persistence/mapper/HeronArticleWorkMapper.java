package org.dromara.heron.persistence.mapper;

import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronArticleWork;
import org.dromara.heron.domain.vo.ArticleWorkVo;

/** 图文工作单持久层。 */
public interface HeronArticleWorkMapper extends BaseMapperPlus<HeronArticleWork, ArticleWorkVo> {

    /** 同一候选在图文线至多有一个工作单。 */
    default HeronArticleWork findByCandidateId(long candidateId) {
        return selectOne(QueryBuilder.lambda(HeronArticleWork.class).eq(HeronArticleWork::getCandidateId, candidateId).build());
    }

    /** 保存版本与审稿都先锁同一工作单；须在短事务内调用。 */
    default HeronArticleWork lockById(long id) {
        return selectOne(QueryBuilder.lambda(HeronArticleWork.class).eq(HeronArticleWork::getId, id).last("FOR UPDATE").build());
    }
}
