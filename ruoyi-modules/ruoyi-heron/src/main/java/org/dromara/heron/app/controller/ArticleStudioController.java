package org.dromara.heron.app.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.heron.content.article.application.ArticleProjectService;
import org.dromara.heron.content.article.application.ArticleReviewService;
import org.dromara.heron.content.article.application.ArticleVersionService;
import org.dromara.heron.content.article.application.ArticleVisualService;
import org.dromara.heron.content.article.application.ArticleVoiceService;
import org.dromara.heron.domain.HeronArticleReview;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronArticleVisual;
import org.dromara.heron.domain.HeronArticleVoiceProfile;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

import java.util.List;

/** 图文工作台：版本、审稿、文风、视觉。 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/article")
public class ArticleStudioController {

    private final ArticleVersionService versions;
    private final ArticleReviewService reviews;
    private final ArticleVoiceService voices;
    private final ArticleVisualService visuals;
    private final ArticleProjectService projects;
    private final HeronAccessService access;

    @GetMapping("/projects/{projectId}/versions")
    @SaCheckPermission("heron:articleProject:query")
    public R<List<HeronArticleVersion>> versions(@PathVariable long projectId) {
        long actor = access.requireActor();
        projects.get(projectId, actor, LoginHelper.isSuperAdmin(actor));
        return R.ok(versions.list(projectId));
    }

    @GetMapping("/versions/{versionId}")
    @SaCheckPermission("heron:articleProject:query")
    public R<HeronArticleVersion> version(@PathVariable long versionId) {
        return R.ok(versions.get(versionId));
    }

    @PostMapping("/versions/{versionId}/revisions")
    @SaCheckPermission("heron:articleProject:edit")
    public R<HeronArticleVersion> revise(@PathVariable long versionId, @RequestBody RevisionRequest request) {
        long actor = access.requireActor();
        requireProject(versions.get(versionId), actor);
        return R.ok(versions.revise(versionId, request.article(), request.reason(), actor));
    }

    @GetMapping("/versions/{versionId}/diff")
    @SaCheckPermission("heron:articleProject:query")
    public R<ArticleVersionService.VersionDiff> diff(@PathVariable long versionId, @RequestParam long against) {
        return R.ok(versions.diff(against, versionId));
    }

    @PostMapping("/versions/{versionId}/reviews")
    @SaCheckPermission("heron:articleReview:submit")
    public R<HeronArticleReview> review(@PathVariable long versionId, @RequestBody ReviewRequest request) {
        long actor = access.requireActor();
        requireProject(versions.get(versionId), actor);
        return R.ok(reviews.submit(versionId, request.reviewType(), request.reviewerIdentity(),
            request.independent(), request.decision(), request.issues(), request.contentSha256(), actor));
    }

    @GetMapping("/versions/{versionId}/reviews")
    @SaCheckPermission("heron:articleReview:query")
    public R<List<HeronArticleReview>> reviews(@PathVariable long versionId) {
        return R.ok(reviews.list(versionId));
    }

    @GetMapping("/versions/{versionId}/quality-decision")
    @SaCheckPermission("heron:articleReview:query")
    public R<ArticleReviewService.QualityDecision> qualityDecision(@PathVariable long versionId) {
        return R.ok(reviews.decision(versionId));
    }

    @GetMapping("/voice-profiles")
    @SaCheckPermission("heron:articleProject:query")
    public R<List<HeronArticleVoiceProfile>> voiceProfiles(@RequestParam(required = false) String accountId) {
        return R.ok(voices.list(accountId));
    }

    @PostMapping("/voice-profiles")
    @SaCheckPermission("heron:articleProject:edit")
    public R<HeronArticleVoiceProfile> saveVoice(@RequestBody VoiceRequest request) {
        return R.ok(voices.save(request.accountId(), request.version(), request.rules(),
            request.positiveArtifactId(), request.negativeArtifactId(), access.requireActor()));
    }

    @GetMapping("/versions/{versionId}/visuals")
    @SaCheckPermission("heron:articleProject:query")
    public R<List<HeronArticleVisual>> visuals(@PathVariable long versionId) {
        return R.ok(visuals.list(versionId));
    }

    @PostMapping("/versions/{versionId}/visuals/{slotId}/replace")
    @SaCheckPermission("heron:articleProject:edit")
    public R<HeronArticleVisual> replaceVisual(@PathVariable long versionId, @PathVariable String slotId,
                                               @RequestBody VisualReplaceRequest request) {
        long actor = access.requireActor();
        requireProject(versions.get(versionId), actor);
        return R.ok(visuals.replace(versionId, slotId, request.assetId(), request.caption(),
            request.rightsStatus(), actor));
    }

    private void requireProject(HeronArticleVersion version, long actor) {
        if (version.getProjectId() != null) {
            projects.get(version.getProjectId(), actor, LoginHelper.isSuperAdmin(actor));
        }
    }

    public record RevisionRequest(JsonNode article, String reason) {
    }

    public record ReviewRequest(String reviewType, String reviewerIdentity, boolean independent,
                                String decision, JsonNode issues, String contentSha256) {
    }

    public record VoiceRequest(String accountId, String version, JsonNode rules,
                               Long positiveArtifactId, Long negativeArtifactId) {
    }

    public record VisualReplaceRequest(String assetId, String caption, String rightsStatus) {
    }
}
