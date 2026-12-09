package org.dromara.heron.app.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.PageResult;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.heron.content.article.ArticleV3RunService;
import org.dromara.heron.content.article.application.ArticleProjectService;
import org.dromara.heron.content.article.application.ArticleRunService;
import org.dromara.heron.content.topic.TopicReservationService;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronArticleRun;
import org.dromara.heron.domain.HeronArticleTask;
import org.dromara.heron.domain.bo.ProductionQueryBo;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionTaskVo;
import org.dromara.heron.api.IProductionService;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 图文项目与 Run/Task 编排接口；同步请求只创建任务或改明确状态。 */
@Validated
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/article")
public class ArticleProjectController {

    private final ArticleProjectService projects;
    private final ArticleRunService runs;
    private final ArticleV3RunService v3Runs;
    private final TopicReservationService reservations;
    private final IProductionService productionService;
    private final HeronAccessService access;

    @GetMapping("/projects")
    @SaCheckPermission("heron:articleProject:query")
    public R<PageResult<HeronArticleProject>> page(PageQuery pageQuery,
                                                   @RequestParam(required = false) String status) {
        long actor = access.requireActor();
        return R.ok(projects.page(pageQuery, status, actor, LoginHelper.isSuperAdmin(actor)));
    }

    @PostMapping("/projects")
    @SaCheckPermission("heron:articleProject:add")
    @Log(title = "图文项目创建", businessType = BusinessType.INSERT)
    public R<HeronArticleProject> create(@Valid @RequestBody ProjectCreate input) {
        long actor = access.requireActor();
        HeronArticleProject project = projects.create(input.title(), input.accountId(), input.topicId(),
            input.angle(), input.legacyWorkId(), input.reservationId(), actor);
        return R.ok(project);
    }

    @GetMapping("/projects/{id}")
    @SaCheckPermission("heron:articleProject:query")
    public R<HeronArticleProject> get(@PathVariable long id) {
        long actor = access.requireActor();
        return R.ok(projects.get(id, actor, LoginHelper.isSuperAdmin(actor)));
    }

    @GetMapping("/projects/{id}/runs")
    @SaCheckPermission("heron:articleProject:query")
    public R<List<HeronArticleRun>> projectRuns(@PathVariable long id) {
        long actor = access.requireActor();
        return R.ok(projects.runs(id, actor, LoginHelper.isSuperAdmin(actor)));
    }

    /**
     * 图文项目下的 V3 生产 Run 列表。
     *
     * <p>旧 {@code /runs} 是七阶段遗留账本；V3 六阶段任务在 production_task/run_task。
     * 前端据此展示后端下发阶段，而不是在页面硬编码阶段数量和名称。</p>
     */
    @GetMapping("/projects/{id}/v3-runs")
    @SaCheckPermission("heron:articleProject:query")
    public R<List<ProductionTaskVo>> projectV3Runs(@PathVariable long id) {
        long actor = access.requireActor();
        projects.get(id, actor, LoginHelper.isSuperAdmin(actor));
        ProductionQueryBo query = new ProductionQueryBo();
        query.setBizType(ProductionBizType.article_v3);
        query.setBizId(id);
        return R.ok(productionService.queryPageList(query, new PageQuery(50, 1)).getRows().stream().toList());
    }

    @PostMapping("/projects/{id}/runs")
    @SaCheckPermission("heron:articleProject:generate")
    @Log(title = "图文 Run 创建", businessType = BusinessType.INSERT)
    public R<HeronArticleRun> createRun(@PathVariable long id, @Valid @RequestBody RunCreate input) {
        long actor = access.requireActor();
        projects.get(id, actor, LoginHelper.isSuperAdmin(actor));
        return R.ok(runs.create(id, input.triggerType(), input.inputHash(), actor));
    }

    @PostMapping("/projects/{id}/v3-runs")
    @SaCheckPermission("heron:articleProject:generate")
    @Log(title = "图文 V3 Run 创建", businessType = BusinessType.INSERT)
    public R<ArticleV3RunService.Receipt> createV3Run(@PathVariable long id,
                                                      @Valid @RequestBody V3RunCreate input) {
        long actor = access.requireActor();
        return R.ok(v3Runs.create(id, new ArticleV3RunService.Command(input.title(), input.url(),
            input.selector(), input.sourceId(), input.accountId(), input.provider(), null,
            input.formatProfile(), input.supplementarySources().stream()
                .map(source -> new ArticleV3RunService.SourceSpec(source.url(), source.selector(),
                    source.sourceId(), source.publisher())).toList()), actor));
    }

    @GetMapping("/runs/{id}")
    @SaCheckPermission("heron:articleProject:query")
    public R<ArticleRunService.RunView> run(@PathVariable long id) {
        long actor = access.requireActor();
        return R.ok(runs.view(id, actor, LoginHelper.isSuperAdmin(actor)));
    }

    @PostMapping("/runs/{id}/stages/{stage}/complete")
    @SaCheckPermission("heron:articleProject:edit")
    @Log(title = "图文阶段完成", businessType = BusinessType.UPDATE)
    public R<ArticleRunService.RunView> completeStage(@PathVariable long id, @PathVariable String stage,
                                                       @RequestBody(required = false) StageComplete input) {
        long actor = access.requireActor();
        return R.ok(runs.completeStage(id, stage.toUpperCase(), input == null ? null : input.outputArtifactId(), actor));
    }

    @PostMapping("/runs/{id}/cancel")
    @SaCheckPermission("heron:articleProject:edit")
    @Log(title = "图文 Run 取消", businessType = BusinessType.UPDATE)
    public R<HeronArticleRun> cancel(@PathVariable long id) {
        return R.ok(runs.cancel(id, access.requireActor()));
    }

    @PostMapping("/tasks/{id}/retry")
    @SaCheckPermission("heron:articleProject:edit")
    @Log(title = "图文阶段重试", businessType = BusinessType.UPDATE)
    public R<HeronArticleTask> retry(@PathVariable long id) {
        return R.ok(runs.retryByTaskId(id, access.requireActor()));
    }

    public record ProjectCreate(@NotBlank @Size(max = 300) String title,
                                @NotBlank @Pattern(regexp = "[a-z][a-z0-9-]{0,63}") String accountId,
                                Long topicId, @Size(max = 500) String angle, Long legacyWorkId,
                                Long reservationId) {
    }

    public record RunCreate(@Size(max = 24) String triggerType,
                            @NotBlank @Pattern(regexp = "[0-9a-f]{64}") String inputHash) {
    }

    public record V3RunCreate(@Size(max = 300) String title,
                              @NotBlank @Size(max = 2000) String url,
                              @NotBlank @Size(max = 300) String selector,
                              Long sourceId,
                              @Size(max = 64) String accountId,
                              @Size(max = 64) String provider,
                              @Size(max = 32) String formatProfile,
                              @Size(max = 2) List<V3SupplementarySource> supplementarySources) {
        public V3RunCreate {
            supplementarySources = supplementarySources == null ? List.of() : supplementarySources;
        }
    }

    /** 补充研究来源：URL 与正文选择器必填；最多两条，服务层再做去重与协议校验。 */
    public record V3SupplementarySource(@Size(max = 2000) String url, @Size(max = 300) String selector,
                                        Long sourceId, @Size(max = 128) String publisher) {
    }

    public record StageComplete(Long outputArtifactId) {
    }
}
