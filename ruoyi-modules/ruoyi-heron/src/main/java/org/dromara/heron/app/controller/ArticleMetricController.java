package org.dromara.heron.app.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.heron.content.article.application.ArticleMetricService;
import org.dromara.heron.content.article.application.ArticleProjectService;
import org.dromara.heron.content.strategy.MetricCapturePlanner;
import org.dromara.heron.domain.HeronArticleMetric;
import org.dromara.heron.domain.HeronArticlePublication;
import org.dromara.heron.domain.HeronArticleStrategyStat;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;

import java.util.List;

/** 发布后指标与策略归因；只做解释性统计，不自动改 Prompt。 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/article")
public class ArticleMetricController {

    private final ArticleMetricService metrics;
    private final ArticleProjectService projects;
    private final HeronAccessService access;

    @PostMapping("/publications/{publicationId}/metrics")
    @SaCheckPermission("heron:articleMetric:add")
    public R<HeronArticleMetric> capture(@PathVariable long publicationId, @RequestBody MetricRequest request) {
        long actor = access.requireActor();
        HeronArticlePublication publication = metrics.publication(publicationId);
        projects.get(publication.getProjectId(), actor, LoginHelper.isSuperAdmin(actor));
        return R.ok(metrics.capture(publicationId, request.windowKey(), request.metricJson(),
            request.sourceType(), request.rawRef(), actor));
    }

    /** 平台后台导出的 CSV：表头映射，不猜列序；单行失败不阻断其他行。 */
    @PostMapping("/metrics/import")
    @SaCheckPermission("heron:articleMetric:add")
    public R<ArticleMetricService.ImportResult> importCsv(@RequestParam("file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new org.dromara.heron.domain.HeronBusinessException(400, "article_metric_csv", "请上传非空 CSV 文件");
        }
        long actor = access.requireActor();
        try {
            return R.ok(metrics.importCsv(file.getInputStream(), actor, LoginHelper.isSuperAdmin(actor)));
        } catch (java.io.IOException e) {
            throw new org.dromara.heron.domain.HeronBusinessException(400, "article_metric_csv", "CSV 读取失败");
        }
    }

    /** 24h / 72h / 7d 采集计划时点；只读，不触发采集。 */
    @GetMapping("/publications/{publicationId}/metrics/plan")
    @SaCheckPermission("heron:articleMetric:query")
    public R<List<MetricCapturePlanner.CaptureWindow>> plan(@PathVariable long publicationId) {
        return R.ok(metrics.planFor(publicationId));
    }

    /** 图文身份回溯：账号、角度、画像版本、路由键；缺环节标 missing。 */
    @GetMapping("/publications/{publicationId}/metrics/traceback")
    @SaCheckPermission("heron:articleMetric:query")
    public R<ArticleMetricService.ArticleTraceback> traceback(@PathVariable long publicationId) {
        return R.ok(metrics.traceback(publicationId));
    }

    @GetMapping("/publications/{publicationId}/metrics")
    @SaCheckPermission("heron:articleMetric:query")
    public R<List<HeronArticleMetric>> list(@PathVariable long publicationId) {
        return R.ok(metrics.list(publicationId));
    }

    @GetMapping("/projects/{projectId}/metrics/overview")
    @SaCheckPermission("heron:articleMetric:query")
    public R<List<ArticleMetricService.PublicationView>> overview(@PathVariable long projectId) {
        long actor = access.requireActor();
        projects.get(projectId, actor, LoginHelper.isSuperAdmin(actor));
        return R.ok(metrics.overview(projectId));
    }

    @PostMapping("/strategy-stats/refresh")
    @SaCheckPermission("heron:articleMetric:edit")
    public R<List<ArticleMetricService.StrategyView>> refresh() {
        return R.ok(metrics.refreshStrategyStats());
    }

    @GetMapping("/strategy-stats")
    @SaCheckPermission("heron:articleMetric:query")
    public R<List<HeronArticleStrategyStat>> stats() {
        return R.ok(metrics.strategyStats());
    }

    public record MetricRequest(String windowKey, JsonNode metricJson, String sourceType, String rawRef) {
    }
}
