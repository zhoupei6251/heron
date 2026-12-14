package org.dromara.heron.app.controller.video;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.redis.annotation.RepeatSubmit;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.domain.bo.ReferenceCardDraftBo;
import org.dromara.heron.domain.vo.ReferenceCardVo;
import org.dromara.heron.video.workbench.ReferenceCardManagementService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 参考卡工作台；查看、调和和上下架分别受权限约束。 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/referenceCard")
public class ReferenceCardController extends BaseController {

    private final ReferenceCardManagementService cards;

    /** 按状态、来源、标题分页查询工作台摘要。 */
    @SaCheckPermission("heron:referenceCard:list")
    @GetMapping("/list")
    public R<PageResult<ReferenceCardVo>> list(@RequestParam(defaultValue = "") @Size(max = 16) String status,
            @RequestParam(required = false) @Size(max = 160) String sourceRepo,
            @RequestParam(required = false) @Size(max = 120) String keyword, PageQuery pageQuery) {
        return R.ok(cards.page(status, sourceRepo, keyword, pageQuery));
    }

    /** 查询单张卡的原文与调和信息。 */
    @SaCheckPermission("heron:referenceCard:list")
    @GetMapping("/{id}")
    public R<ReferenceCardVo.Detail> detail(@PathVariable @Positive long id) {
        return R.ok(cards.detail(id));
    }

    /** 列出可关联的导演货架配方。 */
    @SaCheckPermission("heron:referenceCard:list")
    @GetMapping("/options")
    public R<List<ReferenceCardVo.Option>> options() {
        return R.ok(cards.options());
    }

    /** 保存草稿并拒绝覆盖较新的版本。 */
    @SaCheckPermission("heron:referenceCard:edit")
    @Log(title = "保存参考卡调和稿", businessType = BusinessType.UPDATE, isSaveRequestData = false)
    @RepeatSubmit
    @PutMapping("/{id}/draft")
    public R<Void> draft(@PathVariable @Positive long id, @RequestParam @PositiveOrZero @Max(2147483646) int version,
            @Validated @RequestBody ReferenceCardDraftBo draft) {
        cards.saveDraft(id, version, draft);
        return R.ok();
    }

    /** 从 raw 技法卡自动补一份调和草稿；只写草稿，不改上架状态。 */
    @SaCheckPermission("heron:referenceCard:edit")
    @Log(title = "生成参考卡调和草稿", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PutMapping("/{id}/autofill")
    public R<Void> autofill(@PathVariable @Positive long id,
            @RequestParam @PositiveOrZero @Max(2147483646) int version) {
        cards.autofill(id, version);
        return R.ok();
    }

    /** 审核者上架当前已保存的调和稿。 */
    @SaCheckPermission("heron:referenceCard:curate")
    @Log(title = "参考卡上架", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PutMapping("/{id}/shelf")
    public R<Void> shelve(@PathVariable @Positive long id, @RequestParam @PositiveOrZero @Max(2147483646) int version) {
        cards.shelve(id, version);
        return R.ok();
    }

    /** 审核者让参考卡退出后续导演任务；内容仍可追溯。 */
    @SaCheckPermission("heron:referenceCard:curate")
    @Log(title = "参考卡下架", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PutMapping("/{id}/retire")
    public R<Void> retire(@PathVariable @Positive long id, @RequestParam @PositiveOrZero @Max(2147483646) int version) {
        cards.retire(id, version);
        return R.ok();
    }
}
