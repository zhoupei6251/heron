package org.dromara.heron.persistence.mapper;

import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronArticleSandboxBundle;

/** 沙箱冻结包持久层；ZIP 字节不进入业务视图。 */
public interface HeronArticleSandboxBundleMapper extends BaseMapperPlus<HeronArticleSandboxBundle, HeronArticleSandboxBundle> {
    /** 查同一版本已冻结的相同字节包，仅加载其元数据。 */
    default HeronArticleSandboxBundle findDigest(long versionId, String sha256) {
        var query = QueryBuilder.lambda(HeronArticleSandboxBundle.class).eq(HeronArticleSandboxBundle::getVersionId, versionId)
            .eq(HeronArticleSandboxBundle::getBundleSha256, sha256).build();
        query.select(HeronArticleSandboxBundle.class, field -> !"archive".equals(field.getProperty()));
        return selectOne(query);
    }
}
