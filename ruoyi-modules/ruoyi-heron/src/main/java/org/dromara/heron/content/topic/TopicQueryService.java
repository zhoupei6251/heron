package org.dromara.heron.content.topic;

import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronTopic;
import org.dromara.heron.persistence.mapper.HeronTopicMapper;
import org.springframework.stereotype.Service;

/** 主题列表查询；只读，不返回伪造热度。 */
@Service
@RequiredArgsConstructor
public class TopicQueryService {

    private final HeronTopicMapper topics;

    public PageResult<HeronTopic> page(PageQuery pageQuery) {
        var page = topics.selectPage(pageQuery.build(), QueryBuilder.lambda(HeronTopic.class)
            .orderByDesc(HeronTopic::getLastSeenAt).build());
        return PageResult.build(page.getRecords(), page.getTotal());
    }
}
