package org.dromara.heron.article.pipeline;
import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.article.claim.ArticleClaimAuditService;
import org.dromara.heron.article.claim.ArticleClaimCompiler;
import org.dromara.heron.article.claim.ArticleDocument;
import org.dromara.heron.article.claim.ArticlePlan;
import org.dromara.heron.article.publish.ArticleSandboxPublisher;
import org.dromara.heron.article.workbench.ArticleArtifactService;
import org.dromara.heron.article.workbench.ArticleEvidenceService;
import org.dromara.heron.article.workbench.ArticleProjectService;
import org.dromara.heron.article.workbench.ArticleReviewService;
import org.dromara.heron.article.workbench.ArticleVisualService;
import org.dromara.heron.config.properties.ArticleClaimProperties;
import org.dromara.heron.config.properties.ArticlePipelineProperties;
import org.dromara.heron.domain.HeronArticleArtifact;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronArticleWork;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.intake.profile.AccountProfileService;
import org.dromara.heron.intake.topic.TopicFrozenSourceResolver;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.dromara.heron.persistence.mapper.HeronArticleWorkMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTopicReservationMapper;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;

/**
 * 版本冻结的唯一持久化实现：Work/Version、证据、审计、视觉、审稿与 ZIP 同事务落库。
 */
@Slf4j(topic = "org.dromara.heron.article.pipeline.ArticleStageService")
final class ArticleStageFreeze extends ArticleStageSupport {

    private final ArticleBundleService bundles;
    private final ArticleEvidenceService evidence;
    private final ArticleVisualService visuals;
    private final ArticleReviewService reviews;
    private final ArticleProjectService projects;
    private final ArticleClaimAuditService audits;
    private final HeronArticleWorkMapper works;
    private final HeronArticleVersionMapper versions;
    private final HeronArticleProjectMapper projectMapper;
    private final HeronProductionTaskMapper productions;
    private final HeronTopicReservationMapper reservations;
    private final TopicFrozenSourceResolver frozenSources;

    ArticleStageFreeze(ArticleAutoContent content, ArticleBundleService bundles, ArticleArtifactService artifacts,
                       ArticleEvidenceService evidence, ArticleVisualService visuals, ArticleReviewService reviews,
                       ArticleProjectService projects, ArticleClaimAuditService audits,
                       HeronArticleWorkMapper works, HeronArticleVersionMapper versions,
                       HeronArticleProjectMapper projectMapper, HeronProductionTaskMapper productions,
                       AccountProfileService accountProfiles, ArticlePipelineProperties pipelinePolicy, ArticleClaimProperties claimPolicy,
                       HeronTopicReservationMapper reservations, TopicFrozenSourceResolver frozenSources) {
        super(content, artifacts, accountProfiles, pipelinePolicy, claimPolicy);
        this.bundles=bundles; this.evidence=evidence; this.visuals=visuals; this.reviews=reviews;
        this.projects=projects; this.audits=audits; this.works=works; this.versions=versions;
        this.projectMapper=projectMapper; this.productions=productions;
        this.reservations=reservations; this.frozenSources=frozenSources;
    }

    /** 冻结：生成新版本身份，写证据/审稿/视觉账本并构建 ZIP；重复执行按同一版本恢复。 */
    ProductionResultVo freeze(ProductionRunVo run, JsonNode input) {
        HeronProductionTask task = lockTask(run.taskId());
        if (task.getVersionId() != null) {
            HeronArticleVersion existing = versions.selectById(task.getVersionId());
            if (existing != null) {
                log.info("图文冻结重试复用已有版本 projectId={} taskId={} versionId={}",
                    run.bizId(), run.taskId(), existing.getId());
                return existingFreeze(existing, run.taskId());
            }
            log.warn("图文冻结任务版本指针失效，重新创建 projectId={} taskId={} staleVersionId={}",
                run.bizId(), run.taskId(), task.getVersionId());
        }
        long versionId = IdUtil.getSnowflakeNextId();
        long workId = IdUtil.getSnowflakeNextId();
        ObjectNode frozen = ((ObjectNode) input).deepCopy();
        frozen.put("versionId", versionId).put("workId", workId);
        log.info("图文冻结开始 projectId={} taskId={} versionId={} workId={}",
            run.bizId(), run.taskId(), versionId, workId);
        return persist(run, frozen, versionId, workId);
    }

    /** 锁住执行任务，让同一任务的并发冻结串行；拿到锁后读取的 versionId 才是最新回执。 */
    HeronProductionTask lockTask(long taskId) {
        HeronProductionTask task = productions.selectOne(QueryBuilder.lambda(HeronProductionTask.class)
            .eq(HeronProductionTask::getId, taskId).last("FOR UPDATE").build());
        if (task == null) {
            throw new HeronBusinessException(404, "article_task_not_found", "图文执行任务不存在：" + taskId);
        }
        return task;
    }

    /** 已提交版本只复用经过字节校验的原冻结包，不重组包，也不返回空包成功。 */
    ProductionResultVo existingFreeze(HeronArticleVersion version, long taskId) {
        var bundle = artifacts.requireRunBundle(version.getId(), taskId);
        ArticleSandboxPublisher.validateArchive(artifacts.read(bundle.getId()), bundle.getSha256(), version.getContentSha256());
        ArticleReviewService.QualityDecision decision = reviews.decision(version.getId());
        JsonNode semantic = latestJson(version.getId(), "SEMANTIC");
        ObjectNode out = JSON.createObjectNode()
            .put("versionId", version.getId())
            .put("workId", version.getWorkId())
            .put("bundleArtifactId", bundle.getId())
            .put("bundleSha256", bundle.getSha256())
            .put("finalStatus", decision == null ? "NEEDS_REVIEW" : decision.finalStatus())
            .put("publishAllowed", decision != null && decision.publishAllowed())
            .put("allReviewersIndependent", decision != null && decision.allReviewersIndependent())
            .put("semanticStatus", semantic == null ? "UNAVAILABLE" : semantic.path("status").asString("UNAVAILABLE"))
            .put("semanticComplete", semantic != null && semantic.path("complete").asBoolean(false))
            .put("semanticReviewedClaims", semantic == null ? 0 : semantic.path("reviewedClaims").asInt(0))
            .put("semanticExpectedClaims", semantic == null ? 0 : semantic.path("expectedClaims").asInt(0))
            .put("reused", true);
        return result(out);
    }

    /** 读取版本下某类最新文本产物；缺失或不可解析时返回 null，恢复路径不因此失败。 */
    JsonNode latestJson(long versionId, String kind) {
        HeronArticleArtifact artifact = artifacts.latest(versionId, kind);
        if (artifact == null) return null;
        try {
            return JSON.readTree(new String(artifacts.read(artifact.getId()), StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            log.warn("图文冻结恢复读取产物失败 versionId={} kind={} artifactId={}",
                versionId, kind, artifact.getId());
            return null;
        }
    }

    /** 组装：过渡图 article-legacy 的冻结阶段；新图由 bundle.freeze 走同一持久化实现。 */
    ProductionResultVo assemble(ProductionRunVo run, JsonNode input) {
        long versionId = input.path("versionId").asLong(0);
        long workId = input.path("workId").asLong(0);
        if (versionId <= 0 || workId <= 0) throw new HeronBusinessException(409, "article_assemble_ref", "缺少版本引用");
        return persist(run, input, versionId, workId);
    }

    /**
     * 版本冻结的唯一持久化实现：创建（或复用）Work/Version，写证据、审计、视觉、审稿和 ZIP。
     *
     * <p>versionId 由调用方提供；重复执行冻结阶段会按同一 ID 复用已有版本，不会生成第二份。
     */
    ProductionResultVo persist(ProductionRunVo run, JsonNode input, long versionId, long workId) {
        long projectId = run.bizId();
        long actor = input.path("ownerId").asLong(0);
        // 项目行锁把同一项目的版本号分配串行化，避免 nextVersionNo 并发撞唯一键。
        HeronArticleProject project = projectMapper.selectOne(QueryBuilder.lambda(HeronArticleProject.class)
            .eq(HeronArticleProject::getId, projectId).last("FOR UPDATE").build());
        if (project == null) throw new HeronBusinessException(404, "article_project_not_found", "图文项目不存在");
        long previous = input.path("previousVersionId").asLong(0);
        if (previous > 0 && !Objects.equals(project.getLatestVersionId(), previous)) {
            throw new HeronBusinessException(409, "article_rework_stale", "修订期间已有更新版本，请基于最新稿重新修订");
        }

        JsonNode article = readArtifactJson(input.path("documentArtifactId").asLong(0), "成稿");
        JsonNode plan = readArtifactJson(input.path("planArtifactId").asLong(0), "策划");
        ArticlePlan planSnapshot = ArticlePlan.fromLegacy(plan);
        JsonNode quality = readArtifactJson(input.path("qualityArtifactId").asLong(0), "质量报告");
        JsonNode snapshotJson = readArtifactJson(input.path("snapshotArtifactId").asLong(0), "证据快照");
        JsonNode auditJson = readArtifactJson(input.path("auditArtifactId").asLong(0), "Claim 审计");
        long semanticArtifactId = input.path("semanticArtifactId").asLong(0);
        JsonNode semantic = semanticArtifactId > 0 ? readArtifactJson(semanticArtifactId, "独立复核")
            : JSON.createObjectNode().put("available", false).put("reason", "semantic_artifact_missing");
        ArticleDocument document = ArticleDocument.fromLegacy(article);
        ArticleClaimCompiler.Compiled compiled = ArticleClaimCompiler.Compiled.restore(document, snapshotJson,
            auditJson.path("claims"), auditJson);
        String contentSha = sha(article.toString());

        HeronArticleWork work = works.selectById(workId);
        if (work == null) {
            work = new HeronArticleWork();
            work.setId(workId);
            work.setProjectId(projectId);
            work.setOwnerId(actor);
            String workTitle = input.path("title").asString("");
            // heron_article_work.candidate_title 是旧表 200 字符列；项目标题允许 300，工作单必须截断保存。
            work.setCandidateTitle(workTitle.length() > 200 ? workTitle.substring(0, 200) : workTitle);
            work.setEvidenceSnapshot(sandboxSourceEvidence(run, project, input));
            work.setLatestVersionId(versionId);
            work.setCreateBy(actor);
            work.setUpdateBy(actor);
            work.setCreateTime(LocalDateTime.now(ZoneOffset.UTC));
            work.setUpdateTime(LocalDateTime.now(ZoneOffset.UTC));
            works.insert(work);
        }
        String authorIdentity = text(input, "authorIdentity");
        if (authorIdentity.isBlank()) {
            throw new HeronBusinessException(409, "article_author_missing", "缺少生成阶段的作者身份");
        }
        HeronArticleVersion version = versions.selectById(versionId);
        if (version == null) {
            version = new HeronArticleVersion();
            version.setId(versionId);
            version.setWorkId(workId);
            version.setVersionNo(nextVersionNo(projectId));
            version.setContentSnapshot(article.toString());
            version.setContentSha256(contentSha);
            version.setAuthorIdentity(authorIdentity);
            version.setReviewStatus("pending");
            version.setProjectId(projectId);
            version.setProductionTaskId(run.taskId());
            if (previous > 0) version.setPreviousVersionId(previous);
            version.setPlanArtifactId(input.path("planArtifactId").asLong());
            version.setDocumentArtifactId(input.path("documentArtifactId").asLong());
            version.setAccountProfileVersion(blankToNull(planSnapshot.accountProfileVersion()));
            version.setAccountProfileHash(blankToNull(planSnapshot.accountProfileHash()));
            version.setCreateBy(actor);
            version.setUpdateBy(actor);
            version.setCreateTime(LocalDateTime.now(ZoneOffset.UTC));
            version.setUpdateTime(LocalDateTime.now(ZoneOffset.UTC));
            versions.insert(version);
        } else if (version.getAuthorIdentity() == null || version.getAuthorIdentity().isBlank()) {
            version.setAuthorIdentity(authorIdentity);
            versions.updateById(version);
        } else if (!authorIdentity.equals(version.getAuthorIdentity())) {
            throw new HeronBusinessException(409, "article_author_changed", "冻结版本作者身份不一致");
        }
        if (!Objects.equals(contentSha, version.getContentSha256())) {
            throw new HeronBusinessException(409, "article_version_conflict",
                "冻结版本正文与当前审核产物不一致：" + versionId);
        }

        evidence.record(projectId, versionId, actor, compiled);
        // 版本、证据、审计与质量决策必须同事务：没有 audit 行的版本只能停在 NEEDS_REVIEW。
        audits.record(workId, versionId, actor, compiled);
        visuals.plan(projectId, versionId, document, planSnapshot, compiled.ledger(), actor);
        boolean semanticAvailable = semantic.path("available").asBoolean(false);
        boolean semanticComplete = semantic.path("complete").asBoolean(false);
        int expectedClaims = semantic.path("expectedClaims").asInt(-1);
        boolean factPass = compiled.pass() && semanticAvailable && semanticComplete
            && semantic.path("contradicted").asInt(1) == 0 && semantic.path("insufficient").asInt(1) == 0
            && expectedClaims > 0 && semantic.path("supported").asInt(0) == expectedClaims
            && semantic.path("claims").size() == expectedClaims;
        // 逐条主张全部成立也不能抵消正文中未抽取的无据断言。纯编辑建议不参与准入。
        boolean editorialGatePass = quality.path("scores").path("pass").asBoolean(false);
        boolean editorialPass = compiled.pass() && semanticAvailable && semanticComplete && editorialGatePass
            && semantic.path("editorialPass").asBoolean(false) && semantic.path("editorialIssues").isArray()
            && semantic.path("editorialIssues").isEmpty();
        ObjectNode factIssues = JSON.createObjectNode().put("gate", compiled.gate().summary())
            .put("semanticAvailable", semanticAvailable)
            .put("semanticComplete", semanticComplete)
            .put("semanticStatus", semantic.path("status").asString("UNAVAILABLE"));
        factIssues.set("semanticCoverage", semantic.path("coverage"));
        factIssues.set("semantic", semantic);
        String factDecision = !semanticAvailable ? "UNCALIBRATED"
            : !semanticComplete ? "UNCALIBRATED"
            : factPass ? "PASS" : "REJECT";
        reviews.submitModelReview(versionId, "FACT",
            semanticAvailable ? semantic.path("model").asString("") : null,
            factDecision, factIssues, version.getContentSha256(), actor);
        ObjectNode editorialIssues = JSON.createObjectNode().put("quality", quality.path("summary").asString(""));
        editorialIssues.set("semanticEditorialIssues", semantic.path("editorialIssues"));
        editorialIssues.set("semanticEditorialSuggestions", semantic.path("editorialSuggestions"));
        editorialIssues.put("semanticComplete", semanticComplete);
        editorialIssues.put("semanticStatus", semantic.path("status").asString("UNAVAILABLE"));
        String editorialDecision = !semanticAvailable || !semanticComplete ? "UNCALIBRATED"
            : editorialPass ? "PASS" : "CHANGES_REQUESTED";
        reviews.submitModelReview(versionId, "EDITORIAL",
            semanticAvailable ? semantic.path("model").asString("") : null,
            editorialDecision, editorialIssues, version.getContentSha256(), actor);
        ArticleReviewService.QualityDecision decision = reviews.decision(versionId);

        byte[] archive = bundles.build(article, picks(input, projectId, versionId), quality);
        HeronArticleArtifact bundle = artifacts.store(projectId, null, run.taskId(), versionId, "RENDER",
            archive, "application/zip", "{\"bundleSha256\":\"" + DigestUtil.sha256Hex(archive) + "\"}", actor);
        projects.attachVersion(projectId, versionId, actor);
        // 最终版本必须写回生产任务：Complete 事务用 task.versionId 校验项目当前指针，
        // 不推进会让 Run 已经产出冻结包却在收口时被判为版本归属不一致。
        productions.lambda()
            .set(HeronProductionTask::getVersionId, versionId)
            .eq(HeronProductionTask::getId, run.taskId())
            .update();

        ObjectNode out = JSON.createObjectNode();
        out.put("versionId", versionId).put("bundleArtifactId", bundle.getId())
            .put("bundleSha256", DigestUtil.sha256Hex(archive))
            .put("finalStatus", decision.finalStatus()).put("publishAllowed", decision.publishAllowed())
            .put("allReviewersIndependent", decision.allReviewersIndependent())
            .put("semanticStatus", semantic.path("status").asString("UNAVAILABLE"))
            .put("semanticComplete", semanticComplete)
            .put("semanticReviewedClaims", semantic.path("reviewedClaims").asInt(0))
            .put("semanticExpectedClaims", semantic.path("expectedClaims").asInt(0));
        log.info("图文冻结完成 projectId={} taskId={} versionId={} bundleArtifactId={} finalStatus={}",
            projectId, run.taskId(), versionId, bundle.getId(), decision.finalStatus());
        return result(out);
    }

    int nextVersionNo(long projectId) {
        List<HeronArticleVersion> existing = versions.selectList(QueryBuilder.lambda(HeronArticleVersion.class)
            .eq(HeronArticleVersion::getProjectId, projectId).orderByDesc(HeronArticleVersion::getVersionNo)
            .last("LIMIT 1").build());
        return existing.isEmpty() || existing.getFirst().getVersionNo() == null ? 1 : existing.getFirst().getVersionNo() + 1;
    }

    Map<String, ArticleBundleService.Selection> picks(JsonNode input, long projectId, long versionId) {
        Map<String, ArticleBundleService.Selection> picks = new LinkedHashMap<>();
        JsonNode node = input.path("picks");
        if (node.isObject()) {
            node.properties().forEach(entry -> picks.put(entry.getKey(), ArticleBundleService.Selection.fromStage(entry.getValue())));
        }
        if (picks.isEmpty()) {
            // 纯文字稿没有配图槽位是合法的；真正的槽位缺失由 ArticleBundleService 的契约闸拦截。
            log.debug("图文 组装没有配图选择 projectId={} versionId={}", projectId, versionId);
        }
        return picks;
    }

    /**
     * 仅把可核验来源写给沙箱灰度，不能把请求填的 sourceId 当准入证据。
     *
     * <p>选题预留项目仍逐项匹配冻结线索；没有预留的手工 Run 只登记本项目已冻结并通过字节校验的
     * 取证产物 ID 作为来源标识，且来源地址必须与 Run 输入一致。</p>
     */
    String sandboxSourceEvidence(ProductionRunVo run, HeronArticleProject project, JsonNode research) {
        if (project.getTopicReservationId() == null || project.getTopicId() == null) {
            return project.getTopicReservationId() == null && project.getTopicId() == null
                ? manualSandboxEvidence(run, project, research) : null;
        }
        var reservation = reservations.selectById(project.getTopicReservationId());
        if (reservation == null || !Objects.equals(reservation.getTopicId(), project.getTopicId())) return null;
        JsonNode requested = JSON.readTree(run.inputJson());
        long sourceId = requested.path("sourceId").asLong(0);
        String url = text(requested, "url");
        if (sourceId <= 0 || sourceId != research.path("sourceId").asLong(0) || !url.equals(text(research, "sourceUrl"))
            || !frozenSources.matchesFrozenSource(project.getTopicId(), reservation.getSnapshotItemId(), sourceId, url)) {
            log.info("图文工作单没有可登记的沙箱来源 projectId={} taskId={}", run.bizId(), run.taskId());
            return null;
        }
        var result = JSON.createObjectNode();
        result.putArray("items").addObject().put("sourceId", sourceId).put("sourceUrl", url)
            .put("sourceSha256", text(research, "sourceSha256"));
        return result.toString();
    }

    /** 手工 Run 的沙箱来源证据：来源标识为冻结取证产物 ID，而非请求里任意填写的数字。 */
    private String manualSandboxEvidence(ProductionRunVo run, HeronArticleProject project, JsonNode research) {
        long projectId = project.getId();
        JsonNode requested = JSON.readTree(run.inputJson());
        long artifactId = research.path("sourceArtifactId").asLong(0);
        String url = text(requested, "url");
        String sourceUrl = text(research, "sourceUrl");
        String sourceSha = text(research, "sourceSha256");
        if (artifactId <= 0 || sourceUrl.isBlank() || sourceSha.isBlank() || !url.equals(sourceUrl)) {
            log.info("图文手工 Run 没有可登记的沙箱来源 projectId={} taskId={}", projectId, run.taskId());
            return null;
        }
        String sourceType = text(research, "sourceType");
        String kind = org.dromara.heron.intake.research.SourceType.isNews(
            org.dromara.heron.intake.research.SourceType.normalize(sourceType)) ? "RAW_SOURCE" : "RESEARCH_PACKAGE";
        try {
            verifyArtifact(projectId, artifactId, kind, "");
        } catch (HeronBusinessException e) {
            log.warn("图文手工 Run 冻结取证产物校验失败，不登记沙箱来源 projectId={} taskId={} sourceArtifactId={} reason={}",
                projectId, run.taskId(), artifactId, e.getMessage());
            return null;
        }
        var result = JSON.createObjectNode();
        result.putArray("items").addObject().put("sourceId", artifactId).put("sourceUrl", sourceUrl)
            .put("sourceSha256", sourceSha).put("sourceKind", "manual_frozen_artifact");
        log.info("图文手工 Run 登记冻结取证来源 projectId={} taskId={} sourceId={} url={}",
            projectId, run.taskId(), artifactId, sourceUrl);
        return result.toString();
    }
}

