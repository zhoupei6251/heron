package org.dromara.heron.app.controller.video;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.constraints.NotEmpty;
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
import org.dromara.heron.domain.bo.MediaAssetBo;
import org.dromara.heron.domain.bo.MediaAssetQueryBo;
import org.dromara.heron.domain.bo.MediaAssetSelectionBo;
import org.dromara.heron.domain.vo.MediaAssetSelectionVo;
import org.dromara.heron.domain.vo.MediaAssetVo;
import org.dromara.heron.api.IMediaAssetService;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 素材入库与治理入口；场景选材供 V2 渲染链路调用。
 *
 * <p>权限统一在 {@code heron:mediaAsset:*} 下；写入接口都带 {@code @RepeatSubmit}，避免重复上传或重复改。
 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/mediaAsset")
public class MediaAssetController extends BaseController {

    private final IMediaAssetService mediaAssets;

    /**
     * 分页查询素材，支持名称模糊、许可/类型等值与创建时间范围过滤。
     *
     * <p>权限 {@code heron:mediaAsset:list}。
     *
     * @param bo        查询条件；时间范围走 {@code params}
     * @param pageQuery 分页参数
     * @return 素材分页结果
     */
    @SaCheckPermission("heron:mediaAsset:list")
    @GetMapping("/list")
    public R<PageResult<MediaAssetVo>> list(MediaAssetQueryBo bo, PageQuery pageQuery) {
        return R.ok(mediaAssets.queryPageList(bo, pageQuery));
    }

    /**
     * 按主键查询素材。
     *
     * <p>权限 {@code heron:mediaAsset:query}。
     *
     * @param id 素材 ID
     * @return 素材详情
     * @throws org.dromara.heron.domain.HeronBusinessException 素材不存在（404 {@code media_asset_not_found}）
     */
    @SaCheckPermission("heron:mediaAsset:query")
    @GetMapping("/{id}")
    public R<MediaAssetVo> get(@PathVariable long id) {
        return R.ok(mediaAssets.queryById(id));
    }

    /**
     * 新增素材：表单 JSON + 文件两部分。
     *
     * <p>仅接受 PNG/JPEG 且受大小上限约束；许可必须在白名单内，CC 素材还要求署名。
     * 元数据写入失败时回收已上传对象，不留孤儿文件。权限 {@code heron:mediaAsset:add}。
     *
     * @param bo   素材元数据，使用新增分组校验
     * @param file 图片文件
     * @return 入库后的素材
     * @throws org.dromara.heron.domain.HeronBusinessException 元数据不完整、许可未知或缺署名（400）、
     *         元数据写入失败（503 {@code media_asset_insert_failed}）
     */
    @SaCheckPermission("heron:mediaAsset:add")
    @Log(title = "素材入库", businessType = BusinessType.INSERT)
    @RepeatSubmit
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public R<MediaAssetVo> add(@RequestPart("metadata") @Validated(AddGroup.class) MediaAssetBo bo,
                               @RequestPart("file") MultipartFile file) {
        return R.ok(mediaAssets.insertByBo(bo, file));
    }

    /**
     * 修改素材元数据（不替换文件）。
     *
     * <p>权限 {@code heron:mediaAsset:edit}。
     *
     * @param bo 素材元数据，使用编辑分组校验
     * @return 更新后的素材
     * @throws org.dromara.heron.domain.HeronBusinessException 缺少主键或元数据非法（400）、
     *         素材已被删除或并发冲突（409 {@code media_asset_update_conflict}）
     */
    @SaCheckPermission("heron:mediaAsset:edit")
    @Log(title = "素材修改", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PutMapping
    public R<MediaAssetVo> edit(@Validated(EditGroup.class) @RequestBody MediaAssetBo bo) {
        return R.ok(mediaAssets.updateByBo(bo));
    }

    /**
     * 批量删除素材，单次最多 100 个。
     *
     * <p>权限 {@code heron:mediaAsset:remove}。
     *
     * @param ids 素材主键数组
     * @return 操作结果；成功与否由基座 {@code toAjax} 统一表达
     * @throws org.dromara.heron.domain.HeronBusinessException 主键缺失或超批量（400）、
     *         任一素材不存在或已删除（404 {@code media_asset_not_found}）
     */
    @SaCheckPermission("heron:mediaAsset:remove")
    @Log(title = "素材删除", businessType = BusinessType.DELETE)
    @DeleteMapping("/{ids}")
    public R<Void> remove(@NotEmpty(message = "主键不能为空") @PathVariable Long[] ids) {
        return toAjax(mediaAssets.deleteWithValidByIds(List.of(ids)));
    }

    /**
     * 场景选材：按显式 ID、来源地址或关键词自动匹配取一张许可明确的图片。
     *
     * <p>不适合生产时返回 {@code TEXT_ONLY} 结果并携带 reason code，不抛异常，
     * 由调用方把场景退回纯文字画面。权限 {@code heron:mediaAsset:select}。
     *
     * @param request 场景 ID/序号/类型、显式素材 ID、方向与关键词
     * @return 选中的素材或降级结果
     * @throws org.dromara.heron.domain.HeronBusinessException 场景信息或方向参数非法（400）
     */
    @SaCheckPermission("heron:mediaAsset:select")
    @PostMapping("/select")
    public R<MediaAssetSelectionVo> select(@Validated @RequestBody MediaAssetSelectionBo request) {
        return R.ok(mediaAssets.selectForScene(request));
    }
}
