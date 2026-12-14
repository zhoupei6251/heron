package org.dromara.heron.app.controller.ops;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.validate.AddGroup;
import org.dromara.common.core.validate.EditGroup;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.redis.annotation.RepeatSubmit;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.domain.bo.AssetBo;
import org.dromara.heron.domain.bo.AssetQueryBo;
import org.dromara.heron.domain.bo.AssetVersionBo;
import org.dromara.heron.domain.bo.RunAssetBo;
import org.dromara.heron.domain.vo.AssetVo;
import org.dromara.heron.domain.vo.RunAssetVo;
import org.dromara.heron.api.IAssetService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 视觉资产库入口：资产主档、版本与 Run 使用关系。
 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron")
public class AssetController extends BaseController {

    private final IAssetService assets;

    /**
     * 分页查询资产。
     *
     * @param bo        查询条件
     * @param pageQuery 分页参数
     * @return 资产分页结果
     */
    @SaCheckPermission("heron:asset:list")
    @GetMapping("/assets/list")
    public R<PageResult<AssetVo>> list(AssetQueryBo bo, PageQuery pageQuery) {
        return R.ok(assets.queryPageList(bo, pageQuery));
    }

    /**
     * 查询资产详情与版本。
     *
     * @param id 资产 ID
     * @return 资产详情
     */
    @SaCheckPermission("heron:asset:query")
    @GetMapping("/assets/{id}")
    public R<AssetVo> get(@PathVariable long id) {
        return R.ok(assets.queryById(id));
    }

    /**
     * 新建资产主档。
     *
     * @param bo 资产参数
     * @return 新建后的资产
     */
    @SaCheckPermission("heron:asset:add")
    @Log(title = "视觉资产", businessType = BusinessType.INSERT)
    @RepeatSubmit
    @PostMapping("/assets")
    public R<AssetVo> add(@Validated(AddGroup.class) @RequestBody AssetBo bo) {
        return R.ok(assets.insertByBo(bo));
    }

    /**
     * 编辑资产主档。
     *
     * @param bo 资产参数
     * @return 更新后的资产
     */
    @SaCheckPermission("heron:asset:edit")
    @Log(title = "视觉资产", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PutMapping("/assets")
    public R<AssetVo> edit(@Validated(EditGroup.class) @RequestBody AssetBo bo) {
        return R.ok(assets.updateByBo(bo));
    }

    /**
     * 新增资产版本。
     *
     * @param bo 版本参数
     * @return 更新后的资产详情
     */
    @SaCheckPermission("heron:asset:edit")
    @Log(title = "资产版本", businessType = BusinessType.INSERT)
    @RepeatSubmit
    @PostMapping("/assets/versions")
    public R<AssetVo> addVersion(@Validated @RequestBody AssetVersionBo bo) {
        return R.ok(assets.addVersion(bo));
    }

    /**
     * 为 Run 绑定资产版本。
     *
     * @param runId Run ID
     * @param bo    绑定参数
     * @return 绑定后的使用关系
     */
    @SaCheckPermission("heron:asset:edit")
    @Log(title = "Run 资产绑定", businessType = BusinessType.OTHER)
    @RepeatSubmit
    @PostMapping("/runs/{runId}/assets")
    public R<RunAssetVo> bind(@PathVariable long runId, @Validated @RequestBody RunAssetBo bo) {
        return R.ok(assets.bindRunAsset(runId, bo));
    }

    /**
     * 查询某次 Run 的资产使用。
     *
     * @param runId Run ID
     * @return 使用关系列表
     */
    @SaCheckPermission("heron:asset:query")
    @GetMapping("/runs/{runId}/assets")
    public R<List<RunAssetVo>> runAssets(@PathVariable long runId) {
        return R.ok(assets.listRunAssets(runId));
    }
}
