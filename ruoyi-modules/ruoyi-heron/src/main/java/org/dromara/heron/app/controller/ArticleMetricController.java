package org.dromara.heron.app.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.heron.content.article.application.ArticleMetricService;
import org.dromara.heron.content.article.application.ArticleProjectService;
import org.dromara.heron.domain.HeronArticleMetric;
import org.dromara.heron.domain.HeronArticlePublication;
import org.dromara.heron.domain.HeronArticleStrategyStat;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.springframework.web.bind.annotation.*;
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
            request.sourceType(), actor));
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

    public record MetricRequest(String windowKey, JsonNode metricJson, String sourceType) {
    }
}
