package org.dromara.heron.persistence.mapper;

import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.domain.HeronAsset;
import org.dromara.heron.domain.vo.AssetVo;

/** 资产主档持久层。 */
public interface HeronAssetMapper extends BaseMapperPlus<HeronAsset, AssetVo> {

    /** 按类型与编码查资产。 */
    default HeronAsset byTypeCode(String assetType, String code) {
        return selectOne(QueryBuilder.lambda(HeronAsset.class)
            .eq(HeronAsset::getAssetType, assetType)
            .eq(HeronAsset::getCode, code)
            .build());
    }
}
