package org.dromara.heron.app.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.heron.content.article.application.ArticleArtifactService;
import org.dromara.heron.content.article.application.ArticleEvidenceService;
import org.dromara.heron.domain.HeronArticleArtifact;
import org.dromara.heron.domain.HeronArticleEvidenceSegment;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** 证据与 Claim 查询：前端按 offset 高亮，不依赖模型复述。 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/article")
public class ArticleEvidenceController {

    private final ArticleEvidenceService evidence;
    private final ArticleArtifactService artifacts;

    @GetMapping("/versions/{versionId}/evidence")
    @SaCheckPermission("heron:articleProject:query")
    public R<ArticleEvidenceService.SnapshotView> snapshot(@PathVariable long versionId) {
        return R.ok(evidence.snapshot(versionId));
    }

    @GetMapping("/versions/{versionId}/claims")
    @SaCheckPermission("heron:articleProject:query")
    public R<List<ArticleEvidenceService.ClaimView>> claims(@PathVariable long versionId) {
        return R.ok(evidence.claims(versionId));
    }

    @GetMapping("/evidence-segments/{id}")
    @SaCheckPermission("heron:articleProject:query")
    public R<HeronArticleEvidenceSegment> segment(@PathVariable long id) {
        return R.ok(evidence.segment(id));
    }

    @GetMapping("/artifacts/{id}")
    @SaCheckPermission("heron:articleProject:query")
    public R<String> artifact(@PathVariable long id) {
        HeronArticleArtifact artifact = artifacts.get(id);
        if (!"application/json".equals(artifact.getContentType()) && !"text/plain".equals(artifact.getContentType())) {
            return R.fail("该产物不是文本");
        }
        return R.ok(new String(artifacts.read(id), StandardCharsets.UTF_8));
    }
}
