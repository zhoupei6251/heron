package org.dromara.heron.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.redis.annotation.RepeatSubmit;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.service.IArticleWorkService;
import org.dromara.heron.service.impl.article.ArticleBundleService;
import org.dromara.heron.service.impl.article.ArticleImageSources;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

/** 受权限约束的图文搜图与离线文章包接口，不提供发布入口。 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/articleWork")
public class ArticleAssetsController extends BaseController {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final IArticleWorkService articles;
    private final ArticleImageSources images;
    private final ArticleBundleService bundles;

    /** 搜索指定来源中的候选图，未回查授权前不能据此发布。 */
    @SaCheckPermission("heron:articleWork:edit")
    @GetMapping("/{id}/image-search")
    public R<List<ArticleImageSources.Candidate>> search(@Positive @PathVariable long id, @RequestParam String provider,
                                                          @NotBlank @Size(max = 120) @RequestParam String query) {
        articles.get(id);
        return R.ok(images.search(provider, query));
    }

    /** 将指定冻结版本与选图打包；ZIP 仅供下载预览或人工审稿。 */
    @SaCheckPermission("heron:articleWork:edit")
    @RepeatSubmit
    @Log(title = "图文素材包", businessType = BusinessType.EXPORT, isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping("/{id}/versions/{versionId}/bundle")
    public ResponseEntity<byte[]> bundle(@Positive @PathVariable long id, @Positive @PathVariable long versionId,
                                          @Valid @RequestBody BundleRequest request) {
        var version = articles.version(id, versionId);
        byte[] zip = bundles.build(JSON.readTree(version.getContentSnapshot()), request.picks());
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip"))
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename("article-" + versionId + ".zip").build().toString())
            .header(HttpHeaders.CACHE_CONTROL, "no-store").body(zip);
    }

    /** 配图引用位置 ID 到图源选项的映射。 */
    public record BundleRequest(@NotNull @Size(min = 1, max = 7) Map<String, ArticleBundleService.Selection> picks) { }
}
