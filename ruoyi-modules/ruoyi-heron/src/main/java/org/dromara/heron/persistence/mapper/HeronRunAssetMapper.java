package org.dromara.heron.persistence.mapper;

import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronRunAsset;
import org.dromara.heron.domain.vo.RunAssetVo;

import java.util.List;

/** Run 资产使用关系持久层。 */
public interface HeronRunAssetMapper extends BaseMapperPlus<HeronRunAsset, RunAssetVo> {

    /** 查询某次 Run 的资产使用。 */
    default List<HeronRunAsset> selectByRun(long runId) {
        return selectList(QueryBuilder.lambda(HeronRunAsset.class)
            .eq(HeronRunAsset::getRunId, runId)
            .orderByAsc(HeronRunAsset::getUsageRole)
            .build());
    }

    /** 按 Run + 资产 + 用途查已有关系。 */
    default HeronRunAsset byRunRole(long runId, long assetId, String usageRole) {
        return selectOne(QueryBuilder.lambda(HeronRunAsset.class)
            .eq(HeronRunAsset::getRunId, runId)
            .eq(HeronRunAsset::getAssetId, assetId)
            .eq(HeronRunAsset::getUsageRole, usageRole)
            .build());
    }
}
