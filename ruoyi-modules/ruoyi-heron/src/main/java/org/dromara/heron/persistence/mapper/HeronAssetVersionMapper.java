package org.dromara.heron.persistence.mapper;

import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronAssetVersion;
import org.dromara.heron.domain.vo.AssetVersionVo;

import java.util.List;

/** 资产版本持久层。 */
public interface HeronAssetVersionMapper extends BaseMapperPlus<HeronAssetVersion, AssetVersionVo> {

    /** 按资产查版本，倒序。 */
    default List<HeronAssetVersion> selectByAsset(long assetId) {
        return selectList(QueryBuilder.lambda(HeronAssetVersion.class)
            .eq(HeronAssetVersion::getAssetId, assetId)
            .orderByDesc(HeronAssetVersion::getVersionNo)
            .build());
    }

    /** 资产当前最大版本号；无版本时返回 0。 */
    default int maxVersionNo(long assetId) {
        HeronAssetVersion last = selectOne(QueryBuilder.lambda(HeronAssetVersion.class)
            .eq(HeronAssetVersion::getAssetId, assetId)
            .orderByDesc(HeronAssetVersion::getVersionNo)
            .last("LIMIT 1")
            .build());
        return last == null || last.getVersionNo() == null ? 0 : last.getVersionNo();
    }
}
