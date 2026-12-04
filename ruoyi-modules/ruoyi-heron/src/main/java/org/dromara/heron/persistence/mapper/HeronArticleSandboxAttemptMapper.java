package org.dromara.heron.persistence.mapper;

import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronArticleSandboxAttempt;
import org.dromara.heron.domain.vo.ArticleSandboxAttemptVo;

/** 沙箱尝试；数据库唯一键仲裁账号、槽位与工作单竞争。 */
public interface HeronArticleSandboxAttemptMapper extends BaseMapperPlus<HeronArticleSandboxAttempt, ArticleSandboxAttemptVo> {
    /** 查同一账号、同一槽位的历史尝试，不限定当前状态。 */
    default HeronArticleSandboxAttempt findSlot(String account, String slotKey) {
        return selectOne(QueryBuilder.lambda(HeronArticleSandboxAttempt.class)
            .eq(HeronArticleSandboxAttempt::getAccount, account).eq(HeronArticleSandboxAttempt::getSlotKey, slotKey).build());
    }
}
