package org.dromara.heron.persistence.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronArticleProject;

/** {@link HeronArticleProject} 的基础持久化入口，不承载业务规则。 */
@Mapper
public interface HeronArticleProjectMapper extends BaseMapperPlus<HeronArticleProject, HeronArticleProject> {

    /** 生产领取/收口时锁定项目行，避免同一项目并发创建版本。 */
    default HeronArticleProject lockById(long id) {
        return selectOne(QueryBuilder.lambda(HeronArticleProject.class)
            .eq(HeronArticleProject::getId, id).last("FOR UPDATE").build());
    }
}
