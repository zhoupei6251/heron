package org.dromara.heron.app.controller.article;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.redis.annotation.RepeatSubmit;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.domain.bo.ArticleSandboxSubmitBo;
import org.dromara.heron.domain.vo.ArticleSandboxAttemptVo;
import org.dromara.heron.article.pipeline.ArticleSandboxService;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/** 冻结包、账号灰度沙箱提交和回执；不连接真实发布平台。 */
@Validated
@RestController
@RequiredArgsConstructor
@SaCheckPermission("heron:articleWork:publishSandbox")
@RequestMapping("/heron/articleWork/{id}/versions/{versionId}/sandbox")
public class ArticleSandboxController extends BaseController {
    private final ArticleSandboxService sandbox;

    /** 从服务端选图流程冻结包，返回待确认的包指纹。 */
    @PostMapping("/bundles")
    @RepeatSubmit
    @Log(title = "图文沙箱冻结包", businessType = BusinessType.INSERT, isSaveRequestData = false, isSaveResponseData = false)
    public R<ArticleSandboxService.FrozenBundle> freeze(@Positive @PathVariable long id, @Positive @PathVariable long versionId,
                                                        @Valid @RequestBody ArticleAssetsController.BundleRequest input) {
        return R.ok(sandbox.freeze(id, versionId, input.picks()));
    }

    /** 登记 Run 已冻结的原包，之后仍需人工确认才能提交本地沙箱。 */
    @PostMapping("/bundles/from-run")
    @RepeatSubmit
    @Log(title = "图文沙箱登记 Run 冻结包", businessType = BusinessType.INSERT, isSaveRequestData = false, isSaveResponseData = false)
    public R<ArticleSandboxService.FrozenBundle> freezeFromRun(@Positive @PathVariable long id, @Positive @PathVariable long versionId) {
        return R.ok(sandbox.freezeFromRun(id, versionId));
    }

    /** 下载同一冻结包供提交前核对。 */
    @GetMapping("/bundles/{bundleId}")
    public ResponseEntity<byte[]> download(@Positive @PathVariable long id, @Positive @PathVariable long versionId,
                                           @Positive @PathVariable long bundleId) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip"))
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("article-sandbox-" + bundleId + ".zip").build().toString())
            .header(HttpHeaders.CACHE_CONTROL, "no-store").body(sandbox.download(id, versionId, bundleId));
    }

    /** 人工确认向指定沙箱账号提交一次；请求重放返回原账本。 */
    @PostMapping("/attempts")
    @Log(title = "图文沙箱提交", businessType = BusinessType.INSERT, isSaveRequestData = false, isSaveResponseData = false)
    public R<ArticleSandboxAttemptVo> submit(@Positive @PathVariable long id, @Positive @PathVariable long versionId,
                                            @Valid @RequestBody ArticleSandboxSubmitBo input) {
        return R.ok(sandbox.submit(id, versionId, input));
    }

    /** 分页查看该版本的沙箱尝试；提交响应丢失时也能找到尝试。 */
    @GetMapping("/attempts")
    public R<PageResult<ArticleSandboxAttemptVo>> history(@Positive @PathVariable long id, @Positive @PathVariable long versionId,
                                                          PageQuery pageQuery) {
        return R.ok(sandbox.history(id, versionId, pageQuery));
    }

    /** 查询尝试状态与沙箱回执，不查询外部平台。 */
    @GetMapping("/attempts/{attemptId}")
    public R<ArticleSandboxAttemptVo> attempt(@Positive @PathVariable long id, @Positive @PathVariable long versionId,
                                             @Positive @PathVariable long attemptId) {
        return R.ok(sandbox.attempt(id, versionId, attemptId));
    }

    /** 人工核对已停止、未完成的尝试；不修改原槽位历史。 */
    @PostMapping("/attempts/{attemptId}/resolve-not-submitted")
    @Log(title = "图文沙箱核对", businessType = BusinessType.UPDATE, isSaveRequestData = false, isSaveResponseData = false)
    public R<ArticleSandboxAttemptVo> resolve(@Positive @PathVariable long id, @Positive @PathVariable long versionId,
                                            @Positive @PathVariable long attemptId, @Valid @RequestBody Resolution input) {
        return R.ok(sandbox.resolve(id, versionId, attemptId, input.bundleSha256(), input.stopped(), input.reason()));
    }

    /** 人工核对的指纹、执行停止确认与理由。 */
    public record Resolution(@NotBlank @Pattern(regexp = "[0-9a-f]{64}") String bundleSha256,
                             boolean stopped, @NotBlank @Size(max = 1000) String reason) { }
}
