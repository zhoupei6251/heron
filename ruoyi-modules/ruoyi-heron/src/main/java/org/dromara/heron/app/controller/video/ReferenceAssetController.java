package org.dromara.heron.app.controller.video;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.redis.annotation.RepeatSubmit;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.domain.bo.ReferenceAssetAuthorizeBo;
import org.dromara.heron.domain.bo.ReferenceAssetQueryBo;
import org.dromara.heron.domain.vo.ReferenceAssetVo;
import org.dromara.heron.api.IReferenceAssetService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 参考素材治理：查看状态、人工授权与受控下载。 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/trend/assets")
public class ReferenceAssetController extends BaseController {

    private final IReferenceAssetService referenceAssets;

    /**
     * 分页查询参考素材，支持平台、视频号、状态与许可状态过滤。
     *
     * <p>权限 {@code heron:newsWork:query}。
     *
     * @param bo        查询条件；时间范围走 {@code params}
     * @param pageQuery 分页参数
     * @return 参考素材分页结果
     */
    @SaCheckPermission("heron:newsWork:query")
    @GetMapping("/list")
    public R<PageResult<ReferenceAssetVo>> list(ReferenceAssetQueryBo bo, PageQuery pageQuery) {
        return R.ok(referenceAssets.queryPageList(bo, pageQuery));
    }

    /**
     * 参考素材详情。
     *
     * <p>权限 {@code heron:newsWork:query}。
     *
     * @param id 参考素材 ID
     * @return 参考素材详情
     * @throws org.dromara.heron.domain.HeronBusinessException 素材不存在（404 {@code reference_asset_not_found}）
     */
    @SaCheckPermission("heron:newsWork:query")
    @GetMapping("/{id}")
    public R<ReferenceAssetVo> get(@PathVariable long id) {
        return R.ok(referenceAssets.queryById(id));
    }

    /**
     * 重新检查来源可用性与许可：来源缺失、超时长等记失败；许可未知转待授权，许可明确则直接下载。
     *
     * <p>已进入授权/下载/已定稿状态的素材不再重复检查。权限 {@code heron:newsWork:review}。
     *
     * @param id 参考素材 ID
     * @return 检查后的素材
     * @throws org.dromara.heron.domain.HeronBusinessException 素材不存在（404）、
     *         当前状态不能检查（409 {@code reference_asset_not_checkable}）
     */
    @SaCheckPermission("heron:newsWork:review")
    @Log(title = "检查参考素材", businessType = BusinessType.UPDATE)
    @PostMapping("/{id}/check")
    public R<ReferenceAssetVo> check(@PathVariable long id) {
        return R.ok(referenceAssets.check(id));
    }

    /**
     * 人工授权或限制参考素材：必须填写理由。
     *
     * <p>授权通过后立即尝试下载；拒绝则只落状态，不触发下载。权限 {@code heron:newsWork:publish}。
     *
     * @param id 参考素材 ID
     * @param bo {@code allowed=true} 允许下载，false 限制；理由必填
     * @return 授权后的素材
     * @throws org.dromara.heron.domain.HeronBusinessException 理由为空（400 {@code invalid_argument}）、
     *         素材不存在（404）、当前状态不能授权（409 {@code reference_asset_not_authorizable}）
     */
    @SaCheckPermission("heron:newsWork:publish")
    @Log(title = "参考素材授权", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PostMapping("/{id}/authorize")
    public R<ReferenceAssetVo> authorize(@PathVariable long id, @RequestBody @Validated ReferenceAssetAuthorizeBo bo) {
        return R.ok(referenceAssets.authorize(id, bo.allowed(), bo.reason()));
    }

    /**
     * 受控下载参考素材：占用并发许可与容量额度后下载并定稿到 OSS。
     *
     * <p>失败时回收未定稿对象并写回失败原因；下载中或租约未失效时拒绝重复下载。
     * 权限 {@code heron:newsWork:publish}。
     *
     * @param id 参考素材 ID
     * @return 下载后的素材
     * @throws org.dromara.heron.domain.HeronBusinessException 尚未授权、正在下载、来源不可用（409）、
     *         并发或容量已满（429）、下载中断（503 {@code reference_download_interrupted}）
     */
    @SaCheckPermission("heron:newsWork:publish")
    @Log(title = "获取参考素材", businessType = BusinessType.INSERT)
    @RepeatSubmit
    @PostMapping("/{id}/acquire")
    public R<ReferenceAssetVo> acquire(@PathVariable long id) {
        return R.ok(referenceAssets.acquire(id));
    }
}
