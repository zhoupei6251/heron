package org.dromara.heron.app.controller.article;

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
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.strategy.ArticleTopicStrategy;
import org.dromara.heron.article.workbench.ArticleLaunchService;
import org.dromara.heron.article.workbench.ArticleProjectService;
import org.dromara.heron.article.workbench.ArticleRunService;
import org.dromara.heron.intake.topic.TopicReservationService;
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
    private final ArticleLaunchService productionLaunches;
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
     * 图文项目下的 生产 Run 列表。
     *
     * <p>旧 {@code /runs} 是七阶段遗留账本；六阶段生产任务在 production_task/run_task。
     * 前端据此展示后端下发阶段，而不是在页面硬编码阶段数量和名称。</p>
     */
    @GetMapping("/projects/{id}/production-runs")
    @SaCheckPermission("heron:articleProject:query")
    public R<List<ProductionTaskVo>> projectProductionRuns(@PathVariable long id) {
        long actor = access.requireActor();
        projects.get(id, actor, LoginHelper.isSuperAdmin(actor));
        ProductionQueryBo query = new ProductionQueryBo();
        query.setBizType(ProductionBizType.article_line);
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

    /** 仅返回编辑可选的档案与写作方向，分值和阈值由服务端控制。 */
    /** 图文题材策略定义列表：供前端展示与人工指定，自动路由用同一份定义。 */
    @GetMapping("/topic-strategies")
    @SaCheckPermission("heron:articleProject:query")
    public R<List<ArticleTopicStrategy>> topicStrategies() {
        return R.ok(ArticleTopicStrategy.all());
    }

    @GetMapping("/format-profiles")
    @SaCheckPermission("heron:articleProject:query")
    public R<List<FormatOption>> formatProfiles() {
        return R.ok(ArticleFormatProfile.ids().stream().map(ArticleFormatProfile::resolve)
            .map(profile -> new FormatOption(profile.id(), profile.narrative())).toList());
    }

    public record FormatOption(String id, String narrative) { }

    @PostMapping("/projects/{id}/production-runs")
    @SaCheckPermission("heron:articleProject:generate")
    @Log(title = "图文 Run 创建", businessType = BusinessType.INSERT)
    public R<ArticleLaunchService.Receipt> createProductionRun(@PathVariable long id,
                                                      @Valid @RequestBody ProductionRunCreate input) {
        long actor = access.requireActor();
        return R.ok(productionLaunches.create(id, new ArticleLaunchService.Command(input.title(), input.url(),
            input.selector(), input.sourceId(), input.accountId(), input.provider(), null,
            input.formatProfile(), null, input.supplementarySources().stream()
                .map(source -> new ArticleLaunchService.SourceSpec(source.url(), source.selector(),
                    source.sourceId(), source.publisher())).toList(),
            input.sourceType(), input.evidenceKey(), input.intent(), input.entryIds(), input.evidenceVersion())
            .withTopic(input.topic()), actor));
    }

    /** 从失败 Run 的冻结阶段恢复：默认复用初稿，reviseDraft=true 时先按预检查生成一次最小修订稿。 */
    @PostMapping("/projects/{id}/production-runs/{runId}/resume")
    @SaCheckPermission("heron:articleProject:generate")
    @Log(title = "图文 Run 恢复", businessType = BusinessType.INSERT, isSaveRequestData = false)
    public R<ArticleLaunchService.Receipt> resume(@PathVariable long id, @PathVariable long runId,
                                                  @RequestBody(required = false) Resume input) {
        boolean reviseDraft = input != null && input.reviseDraft();
        return R.ok(productionLaunches.resume(id, runId, reviseDraft, access.requireActor()));
    }

    public record Resume(boolean reviseDraft) { }

    @PostMapping("/projects/{id}/production-runs/{runId}/rework")
    @SaCheckPermission("heron:articleProject:generate")
    @Log(title = "图文同篇修订", businessType = BusinessType.INSERT, isSaveRequestData = false)
    public R<ArticleLaunchService.Receipt> rework(@PathVariable long id, @PathVariable long runId,
                                                  @Valid @RequestBody Rework input) {
        return R.ok(productionLaunches.rework(id, runId, input.versionId(), input.paragraphs(), access.requireActor()));
    }

    public record Rework(long versionId, @Size(min = 1, max = 64) List<@NotBlank @Size(max = 400) String> paragraphs) { }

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

    public record ProductionRunCreate(@Size(max = 300) String title,
                              @Size(max = 2000) String url,
                              @Size(max = 300) String selector,
                              Long sourceId,
                              @Size(max = 64) String accountId,
                              @Size(max = 64) String provider,
                              @Size(max = 32) String formatProfile,
                              @Size(max = 2) List<@jakarta.validation.constraints.NotNull @Valid SupplementarySource> supplementarySources,
                              @Size(max = 32) String sourceType,
                              @Size(max = 128) String evidenceKey,
                              @Size(max = 500) String intent,
                              @Size(max = 50) List<@NotBlank @Size(max = 128) String> entryIds,
                              @Size(max = 128) String evidenceVersion,
                              @Size(max = 32) String topic) {
        public ProductionRunCreate {
            supplementarySources = supplementarySources == null ? List.of() : supplementarySources;
        }
    }

    /** 补充研究来源：URL 与正文选择器必填；最多两条，服务层再做去重与协议校验。 */
    public record SupplementarySource(@Size(max = 2000) String url, @Size(max = 300) String selector,
                                        Long sourceId, @Size(max = 128) String publisher) {
    }

    public record StageComplete(Long outputArtifactId) {
    }
}
