package org.dromara.heron.app.controller.article;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.heron.article.workbench.ArticleEvalService;
import org.dromara.heron.domain.HeronArticleEvalCase;
import org.dromara.heron.domain.HeronArticleEvalResult;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import java.util.List;

/** 离线盲评与人工基线；不做“严格 A/B”宣称。 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/article/eval")
public class ArticleEvalController {

    private final ArticleEvalService eval;
    private final HeronAccessService access;

    @PostMapping("/cases")
    @SaCheckPermission("heron:articleEval:add")
    public R<HeronArticleEvalCase> create(@RequestBody CaseRequest request) {
        return R.ok(eval.create(request.datasetVersion(), request.category(), request.pairKey(),
            request.baselineVersionId(), request.candidateVersionId(), access.requireActor()));
    }

    @GetMapping("/cases")
    @SaCheckPermission("heron:articleEval:query")
    public R<List<HeronArticleEvalCase>> cases(@RequestParam(required = false) String datasetVersion) {
        return R.ok(eval.list(datasetVersion));
    }

    @PostMapping("/cases/{caseId}/label")
    @SaCheckPermission("heron:articleEval:label")
    public R<HeronArticleEvalCase> label(@PathVariable long caseId, @RequestBody LabelRequest request) {
        return R.ok(eval.label(caseId, request.preferred(), request.scores(), request.reviewer(),
            access.requireActor()));
    }

    @PostMapping("/cases/{caseId}/results")
    @SaCheckPermission("heron:articleEval:label")
    public R<HeronArticleEvalResult> result(@PathVariable long caseId, @RequestBody ModelResultRequest request) {
        return R.ok(eval.addModelResult(caseId, request.evaluator(), request.resultJson(), access.requireActor()));
    }

    @GetMapping("/summary")
    @SaCheckPermission("heron:articleEval:query")
    public R<ArticleEvalService.Summary> summary(@RequestParam String datasetVersion) {
        return R.ok(eval.summary(datasetVersion));
    }

    public record CaseRequest(String datasetVersion, String category, String pairKey,
                              long baselineVersionId, long candidateVersionId) {
    }

    public record LabelRequest(String preferred, JsonNode scores, String reviewer) {
    }

    public record ModelResultRequest(String evaluator, JsonNode resultJson) {
    }
}
