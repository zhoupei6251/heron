package org.dromara.heron.service;

import org.dromara.common.core.domain.PageResult;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.heron.domain.bo.AssetBo;
import org.dromara.heron.domain.bo.AssetQueryBo;
import org.dromara.heron.domain.bo.AssetVersionBo;
import org.dromara.heron.domain.bo.RunAssetBo;
import org.dromara.heron.domain.vo.AssetVo;
import org.dromara.heron.domain.vo.RunAssetVo;

import java.util.List;

/**
 * 视觉资产库：主档、不可变版本与 Run 使用关系。
 */
public interface IAssetService {

    /**
     * 分页查询资产。
     *
     * @param bo        查询条件
     * @param pageQuery 分页参数
     * @return 资产分页结果
     */
    PageResult<AssetVo> queryPageList(AssetQueryBo bo, PageQuery pageQuery);

    /**
     * 查询资产详情与版本列表。
     *
     * @param assetId 资产 ID
     * @return 资产详情
     */
    AssetVo queryById(long assetId);

    /**
     * 新建资产主档。
     *
     * @param bo 资产参数
     * @return 新建后的资产
     */
    AssetVo insertByBo(AssetBo bo);

    /**
     * 编辑资产主档。
     *
     * @param bo 资产参数
     * @return 更新后的资产
     */
    AssetVo updateByBo(AssetBo bo);

    /**
     * 新增资产版本；旧版本保持不变。
     *
     * @param bo 版本参数
     * @return 更新后的资产详情
     */
    AssetVo addVersion(AssetVersionBo bo);

    /**
     * 为 Run 绑定资产版本。
     *
     * @param runId Run ID
     * @param bo    绑定参数
     * @return 绑定后的使用关系
     */
    RunAssetVo bindRunAsset(long runId, RunAssetBo bo);

    /**
     * 查询某次 Run 的资产使用。
     *
     * @param runId Run ID
     * @return 使用关系列表
     */
    List<RunAssetVo> listRunAssets(long runId);
}
