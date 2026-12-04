package org.dromara.heron.persistence.mapper;

import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronRunEvent;
import org.dromara.heron.domain.vo.RunEventVo;

import java.util.List;

/** Run 事件持久层。 */
public interface HeronRunEventMapper extends BaseMapperPlus<HeronRunEvent, RunEventVo> {

    /** 查询 seq 之后的事件，供前端断线补发。 */
    default List<HeronRunEvent> selectAfter(long runId, Long afterSeq) {
        var wrapper = QueryBuilder.lambda(HeronRunEvent.class)
            .eq(HeronRunEvent::getRunId, runId);
        if (afterSeq != null) {
            wrapper.gt(HeronRunEvent::getSeq, afterSeq);
        }
        return selectList(wrapper.orderByAsc(HeronRunEvent::getSeq).build());
    }
}
