package org.dromara.heron.app.controller.article;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.redis.annotation.RepeatSubmit;
import org.dromara.common.web.core.BaseController;
import org.dromara.heron.domain.bo.ArticleMarkdownBo;
import org.dromara.heron.domain.bo.ArticleReviewBo;
import org.dromara.heron.domain.bo.ArticleVersionBo;
import org.dromara.heron.domain.vo.ArticleClaimAuditVo;
import org.dromara.heron.domain.vo.ArticleVersionVo;
import org.dromara.heron.domain.vo.ArticleWorkVo;
import org.dromara.heron.api.IArticleWorkService;
import org.dromara.heron.article.claim.ArticleClaimAuditService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/** 热点图文工作单、版本和沙箱审稿接口；不暴露发布动作。 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/articleWork")
public class ArticleWorkController extends BaseController {

    private final IArticleWorkService articles;
    /** 旧单测只构造工作单服务；Claim 审计接口在无 Bean 时返回空结果。 */
    @Autowired(required = false)
    private ArticleClaimAuditService claimAudits;

    /** 从热点候选建单，重复提交返回同一工作单。 */
    @SaCheckPermission("heron:articleWork:add")
    @Log(title = "图文工作单", businessType = BusinessType.INSERT, isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping("/from-candidate/{candidateId}")
    public R<ArticleWorkVo> create(@Positive @PathVariable long candidateId) {
        return R.ok(articles.create(candidateId));
    }

    /** 查询工作单及最新稿件版本 ID。 */
    @SaCheckPermission("heron:articleWork:query")
    @GetMapping("/{id}")
    public R<ArticleWorkVo> get(@Positive @PathVariable long id) {
        return R.ok(articles.get(id));
    }

    /** 查询版本历史。 */
    @SaCheckPermission("heron:articleWork:query")
    @GetMapping("/{id}/versions")
    public R<PageResult<ArticleVersionVo>> history(@Positive @PathVariable long id, PageQuery pageQuery) {
        return R.ok(articles.history(id, pageQuery));
    }

    /** 查询指定版本的冻结稿件和审稿指纹。 */
    @SaCheckPermission("heron:articleWork:query")
    @GetMapping("/{id}/versions/{versionId}")
    public R<ArticleVersionVo> version(@Positive @PathVariable long id, @Positive @PathVariable long versionId) {
        return R.ok(articles.version(id, versionId));
    }

    /** 查询该版本的 Claim 证据链与门禁报告；先走工作单版本校验，避免跨工作单读取。 */
    @SaCheckPermission("heron:articleWork:query")
    @GetMapping("/{id}/versions/{versionId}/claim-audit")
    public R<ArticleClaimAuditVo> claimAudit(@Positive @PathVariable long id, @Positive @PathVariable long versionId) {
        articles.version(id, versionId);
        return R.ok(claimAudits == null ? null : claimAudits.findByVersionId(versionId));
    }

    /** 把当前编辑保存为新版本；请求携带编辑时的最新版本 ID。 */
    @SaCheckPermission("heron:articleWork:edit")
    @RepeatSubmit
    @Log(title = "图文稿件新版本", businessType = BusinessType.INSERT, isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping("/{id}/versions")
    public R<ArticleVersionVo> save(@Positive @PathVariable long id, @Valid @RequestBody ArticleVersionBo bo) {
        return R.ok(articles.saveVersion(id, bo));
    }

    /** 把编辑过的 article.md 导入为新版本；封面留空时沿用上一版。 */
    @SaCheckPermission("heron:articleWork:edit")
    @RepeatSubmit
    @Log(title = "图文稿件导入", businessType = BusinessType.INSERT, isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping("/{id}/versions/import-markdown")
    public R<ArticleVersionVo> importMarkdown(@Positive @PathVariable long id, @Valid @RequestBody ArticleMarkdownBo bo) {
        return R.ok(articles.importMarkdown(id, bo));
    }

    /** 在沙箱记录针对当前版本 SHA-256 的人工结论，不会发布。 */    @SaCheckPermission("heron:articleWork:review")
    @RepeatSubmit
    @Log(title = "图文沙箱审稿", businessType = BusinessType.UPDATE, isSaveRequestData = false, isSaveResponseData = false)
    @PostMapping("/{id}/versions/{versionId}/sandbox-review")
    public R<ArticleVersionVo> review(@Positive @PathVariable long id, @Positive @PathVariable long versionId,
                                      @Valid @RequestBody ArticleReviewBo bo) {
        return R.ok(articles.review(id, versionId, bo));
    }
}
