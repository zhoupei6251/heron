package org.dromara.heron.app.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.heron.content.article.application.ArticleProjectService;
import org.dromara.heron.content.article.application.ArticleVersionService;
import org.dromara.heron.content.publish.toutiao.ArticlePublishService;
import org.dromara.heron.domain.HeronArticlePublishAttempt;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 头条图文发布：Prepare 与 Submit 分离，UNKNOWN 只能 Reconcile/Resolve。 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/article")
public class ArticlePublishController {

    private final ArticlePublishService publish;
    private final ArticleVersionService versions;
    private final ArticleProjectService projects;
    private final HeronAccessService access;

    @PostMapping("/versions/{versionId}/publish/prepare")
    @SaCheckPermission("heron:articlePublish:prepare")
    public R<HeronArticlePublishAttempt> prepare(@PathVariable long versionId, @RequestBody PrepareRequest request) {
        long actor = access.requireActor();
        var version = versions.get(versionId);
        if (version.getProjectId() == null) {
            throw new org.dromara.heron.domain.HeronBusinessException(409, "article_publish_project", "旧版稿件没有 V2 项目");
        }
        projects.get(version.getProjectId(), actor, LoginHelper.isSuperAdmin(actor));
        return R.ok(publish.prepare(versionId, request.accountAlias(), actor));
    }

    @GetMapping("/projects/{projectId}/publish-attempts")
    @SaCheckPermission("heron:articlePublish:query")
    public R<List<HeronArticlePublishAttempt>> attempts(@PathVariable long projectId) {
        long actor = access.requireActor();
        projects.get(projectId, actor, LoginHelper.isSuperAdmin(actor));
        return R.ok(publish.list(projectId));
    }

    @GetMapping("/publish-attempts/{id}")
    @SaCheckPermission("heron:articlePublish:query")
    public R<HeronArticlePublishAttempt> attempt(@PathVariable long id) {
        return R.ok(publish.get(id));
    }

    @PostMapping("/publish-attempts/{id}/submit")
    @SaCheckPermission("heron:articlePublish:submit")
    public R<HeronArticlePublishAttempt> submit(@PathVariable long id) {
        return R.ok(publish.submit(id, access.requireActor()));
    }

    @PostMapping("/publish-attempts/{id}/reconcile")
    @SaCheckPermission("heron:articlePublish:reconcile")
    public R<HeronArticlePublishAttempt> reconcile(@PathVariable long id) {
        return R.ok(publish.reconcile(id, access.requireActor()));
    }

    @PostMapping("/publish-attempts/{id}/resolve")
    @SaCheckPermission("heron:articlePublish:resolve")
    public R<HeronArticlePublishAttempt> resolve(@PathVariable long id, @RequestBody ResolveRequest request) {
        return R.ok(publish.resolve(id, request.published(), request.externalId(), request.url(),
            request.reason(), access.requireActor()));
    }

    public record PrepareRequest(String accountAlias) {
    }

    public record ResolveRequest(boolean published, String externalId, String url, String reason) {
    }
}
