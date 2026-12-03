package org.dromara.heron.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.domain.vo.ArticleAutoRunVo;
import org.dromara.heron.service.impl.article.ArticleAutoRunner;
import org.dromara.heron.service.impl.shared.support.HeronAccessService;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/** 浏览自动槽位回执，不提供 HTTP 触发或绕过开关的入口。 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/articleAuto/runs")
@SaCheckPermission("heron:articleWork:publishSandbox")
public class ArticleAutoRunController extends BaseController {
    private final ArticleAutoRunner runner;
    private final HeronAccessService access;

    /** 仅作者或超管可见的槽位分页。 */
    @GetMapping
    public R<PageResult<ArticleAutoRunVo>> history(PageQuery pageQuery) {
        access.requirePermission("heron:articleWork:query");
        long actor = access.requireActor();
        return R.ok(runner.history(actor, LoginHelper.isSuperAdmin(actor), pageQuery));
    }

    /** 下载本次冻结包，供按实物抽查沙箱样本。 */
    @GetMapping("/{id}/bundle")
    public ResponseEntity<byte[]> bundle(@Positive @PathVariable long id) {
        access.requirePermission("heron:articleWork:query");
        long actor = access.requireActor();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip"))
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("article-auto-" + id + ".zip").build().toString())
            .header(HttpHeaders.CACHE_CONTROL, "no-store").body(runner.downloadBundle(id, actor, LoginHelper.isSuperAdmin(actor)));
    }

    /** 已去平台确认该次发布没有生效时，解除未决账号，不重投文章。 */
    @PostMapping("/{id}/resolve-not-published")
    @SaCheckPermission("heron:articleWork:review")
    @Log(title = "图文未决发布核对", businessType = BusinessType.UPDATE, isSaveRequestData = false, isSaveResponseData = false)
    public R<Void> resolve(@Positive @PathVariable long id, @Valid @RequestBody Resolution input) {
        access.requirePermission("heron:articleWork:publishSandbox");
        access.requirePermission("heron:articleWork:review");
        long actor = access.requireActor();
        runner.resolveAsNotPublished(id, actor, LoginHelper.isSuperAdmin(actor), input.bundleSha256(), input.confirmed(), input.reason());
        return R.ok();
    }

    /** 平台未发表且本次执行结束的人工核对结论。 */
    public record Resolution(@NotBlank @Pattern(regexp = "[0-9a-f]{64}") String bundleSha256,
                             boolean confirmed, @NotBlank @Size(max = 1000) String reason) { }
}
