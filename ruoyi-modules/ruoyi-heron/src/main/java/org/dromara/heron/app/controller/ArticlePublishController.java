package org.dromara.heron.app.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.heron.content.article.application.ArticleProjectService;
import org.dromara.heron.content.article.application.ArticleVersionService;
import org.dromara.heron.content.publish.PublisherCapabilityProbe;
import org.dromara.heron.content.publish.account.PublishAccountService;
import org.dromara.heron.content.publish.account.PublishApprovalService;
import org.dromara.heron.content.publish.toutiao.ArticlePublishService;
import org.dromara.heron.content.publish.toutiao.PublishDispatcher;
import org.dromara.heron.domain.HeronArticlePublishAttempt;
import org.dromara.heron.domain.HeronPublishAccount;
import org.dromara.heron.domain.HeronPublishSession;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** 头条图文发布：Prepare 与 Submit 分离，UNKNOWN 只能 Reconcile/Resolve。 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/heron/article")
public class ArticlePublishController {

    private final ArticlePublishService publish;
    private final PublishAccountService accounts;
    private final PublishApprovalService approvals;
    private final PublishDispatcher dispatcher;
    private final ArticleVersionService versions;
    private final ArticleProjectService projects;
    private final HeronAccessService access;
    private final PublisherCapabilityProbe capability;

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

    @GetMapping("/publish/health")
    @SaCheckPermission("heron:articlePublish:query")
    public R<Map<String, Object>> publishHealth() {
        return R.ok(Map.of("ready", capability.isReady(), "detail", capability.detail()));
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

    @GetMapping("/publish/accounts")
    @SaCheckPermission("heron:articlePublish:query")
    public R<List<HeronPublishAccount>> publishAccounts() {
        return R.ok(accounts.list());
    }

    @PostMapping("/publish/accounts/{account}/activate")
    @SaCheckPermission("heron:articlePublish:manage")
    public R<Void> activateAccount(@PathVariable String account, @RequestBody ActivateRequest request) {
        accounts.activate(account, request.liveEnabled(), access.requireActor());
        return R.ok();
    }

    @PostMapping("/publish/accounts/{account}/approvals")
    @SaCheckPermission("heron:articlePublish:manage")
    public R<Void> approve(@PathVariable String account, @RequestBody ApprovalRequest request) {
        approvals.approve(account, request.scope(), request.expiresAt(), request.evidenceArtifactId(),
            request.note(), access.requireActor());
        return R.ok();
    }

    /** 人工 headed 登录；请求会阻塞到运营完成扫码/短信或超时。 */
    @PostMapping("/publish/accounts/{account}/bootstrap")
    @SaCheckPermission("heron:articlePublish:manage")
    public R<HeronPublishSession> bootstrap(@PathVariable String account) {
        return R.ok(dispatcher.bootstrap(account, access.requireActor()));
    }

    /** 人工登录态检查；不要放进自动调度，避免频繁打开浏览器。 */
    @PostMapping("/publish/accounts/{account}/verify-session")
    @SaCheckPermission("heron:articlePublish:manage")
    public R<HeronPublishSession> verifySession(@PathVariable String account) {
        return R.ok(dispatcher.verifySession(account, access.requireActor()));
    }

    public record PrepareRequest(String accountAlias) {
    }

    public record ActivateRequest(boolean liveEnabled) {
    }

    public record ApprovalRequest(String scope, LocalDateTime expiresAt, Long evidenceArtifactId, String note) {
    }

    public record ResolveRequest(boolean published, String externalId, String url, String reason) {
    }
}
