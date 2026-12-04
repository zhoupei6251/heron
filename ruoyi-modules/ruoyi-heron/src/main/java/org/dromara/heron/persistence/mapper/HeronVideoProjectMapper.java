package org.dromara.heron.persistence.mapper;

import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronVideoProject;
import org.dromara.heron.domain.vo.VideoProjectVo;

/** 视频项目持久层；legacyWorkId 唯一关系用于旧作品桥接。 */
public interface HeronVideoProjectMapper extends BaseMapperPlus<HeronVideoProject, VideoProjectVo> {

    /** 锁定项目行，串行化同一项目的 Run 创建与状态对账。 */
    default HeronVideoProject lockById(long id) {
        return selectOne(QueryBuilder.lambda(HeronVideoProject.class)
            .eq(HeronVideoProject::getId, id)
            .last("FOR UPDATE")
            .build());
    }

    /** 按旧作品 ID 查项目；迁移期桥接使用。 */
    default HeronVideoProject byLegacyWorkId(long workId) {
        return selectOne(QueryBuilder.lambda(HeronVideoProject.class)
            .eq(HeronVideoProject::getLegacyWorkId, workId)
            .build());
    }
}
