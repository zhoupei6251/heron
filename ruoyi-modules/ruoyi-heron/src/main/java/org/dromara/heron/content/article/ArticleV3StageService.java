package org.dromara.heron.content.article;

import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.content.article.application.ArticleArtifactService;
import org.dromara.heron.content.article.application.ArticleEvidenceService;
import org.dromara.heron.content.article.application.ArticleProjectService;
import org.dromara.heron.content.article.application.ArticleQualityReviewService;
import org.dromara.heron.content.article.application.ArticleReviewService;
import org.dromara.heron.content.article.application.ArticleVisualService;
import org.dromara.heron.content.article.v2.ArticleDocument;
import org.dromara.heron.content.article.v2.ArticlePlan;
import org.dromara.heron.content.article.v2.ArticleV2Compiler;
import org.dromara.heron.content.article.v2.ArticleV2AuditService;
import org.dromara.heron.content.research.ArticleResearchPackage;
import org.dromara.heron.content.research.ResearchFetchService;
import org.dromara.heron.content.research.ResearchOutcome;
import org.dromara.heron.content.research.SourceType;
import org.dromara.heron.domain.HeronArticleArtifact;
import org.dromara.heron.domain.HeronArticleProject;
import org.dromara.heron.domain.HeronArticleVersion;
import org.dromara.heron.domain.HeronArticleWork;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.persistence.mapper.HeronArticleProjectMapper;
import org.dromara.heron.persistence.mapper.HeronArticleVersionMapper;
import org.dromara.heron.persistence.mapper.HeronArticleWorkMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 图文 V3 三节点执行器：research.fetch → content.generate → bundle.assemble。
 *
 * <p>节点只通过直接上游的 output_snapshot 传递身份和产物引用，不传大对象；正文、文档、
 * 证据和冻结包都在 {@link ArticleArtifactService} 中按 SHA 内容寻址。这样进程在任一节点
 * 退出后都能从任务输出恢复，不会重新生成第二个 Project/Version。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleV3StageService {

    public static final String NODE_RESEARCH = "research.fetch";
    public static final String NODE_GENERATE = "content.generate";
    public static final String NODE_ASSEMBLE = "bundle.assemble";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ResearchFetchService researchFetch;
    private final ArticleAutoContent content;
    private final ArticleBundleService bundles;
    private final ArticleArtifactService artifacts;
    private final ArticleEvidenceService evidence;
    private final ArticleVisualService visuals;
    private final ArticleReviewService reviews;
    private final ArticleQualityReviewService qualityReview;
    private final ArticleProjectService projects;
    private final ArticleV2AuditService audits;
    private final HeronArticleWorkMapper works;
    private final HeronArticleVersionMapper versions;
    private final HeronArticleProjectMapper projectMapper;
    private final HeronProductionTaskMapper productions;
    private final PlatformTransactionManager transactionManager;

    public ProductionResultVo executeStage(ProductionRunVo run, String nodeKey, String inputJson) {
        JsonNode input = unwrap(readObject(inputJson, "阶段输入不是 JSON 对象"));
        return switch (nodeKey) {
            case NODE_RESEARCH -> research(run, input);
            case NODE_GENERATE -> generate(run, input);
            // 组装是同一 Bean 内部调用，@Transactional 不会经过代理；这里显式开事务。
            case NODE_ASSEMBLE -> Objects.requireNonNull(
                new TransactionTemplate(transactionManager).execute(status -> assemble(run, input)));
            default -> throw new HeronBusinessException(400, "article_v3_stage_unknown", "未知图文阶段：" + nodeKey);
        };
    }

    /**
     * 取证：按冻结 {@link org.dromara.heron.content.research.ResearchRef} 选来源适配器。
     * 只有新闻适配器会抓一次正文并冻结为 RAW_SOURCE；数据集/趋势/知识包读既有快照或本地包，
     * 不发起 HTML 网页抓取。后续节点不得再读实时网页。
     */
    private ProductionResultVo research(ProductionRunVo run, JsonNode input) {
        long projectId = run.bizId();
        long actor = input.path("ownerId").asLong(input.path("actorId").asLong(0));
        ResearchOutcome outcome = researchFetch.fetchFromInput(input);
        ArticleResearchPackage pkg = outcome.pkg();

        if (SourceType.isNews(pkg.sourceType())) {
            String selector = text(input, "selector");
            if (text(input, "title").isBlank() || pkg.ref().url() == null || selector.isBlank()) {
                throw new HeronBusinessException(400, "article_v3_research_input", "取证缺少 title/url/selector");
            }
            if (!pkg.newsBodyReadable()) {
                throw new HeronBusinessException(409, "article_v3_source_empty", "正文取证为空");
            }
            if (!"https".equals(java.net.URI.create(pkg.ref().url()).getScheme())) {
                throw new HeronBusinessException(409, "article_v3_source_url", "正文取证闸：来源没有 HTTPS 正文地址");
            }
        }

        String payload = pkg.bodyHtml() != null ? pkg.bodyHtml() : JSON.writeValueAsString(pkg);
        String artifactKind = SourceType.isNews(pkg.sourceType()) ? "RAW_SOURCE" : "RESEARCH_PACKAGE";
        HeronArticleArtifact raw = artifacts.storeText(projectId, null, run.taskId(), null, artifactKind,
            payload, JSON.createObjectNode().put("sourceType", pkg.sourceType())
                .put("sourceSha256", pkg.contentHash()).toString(), actor);

        ObjectNode out = JSON.createObjectNode();
        out.put("title", pkg.title() != null ? pkg.title() : text(input, "title"));
        out.put("sourceType", pkg.sourceType());
        out.put("sourceUrl", pkg.ref().url());
        out.put("sourceSha256", pkg.contentHash());
        out.put("sourceArtifactId", raw.getId());
        out.put("selector", text(input, "selector"));
        out.put("sourceId", input.path("sourceId").asLong(0));
        out.put("accountId", text(input, "accountId"));
        out.put("ownerId", actor);
        out.put("provider", text(input, "provider"));
        out.set("researchRef", pkg.ref().toJson());
        log.info("图文 V3 取证完成 projectId={} taskId={} sourceType={} sourceArtifactId={}",
            projectId, run.taskId(), pkg.sourceType(), raw.getId());
        return result(out);
    }

    /** 生成：模型、质量闸与 V2 编译只跑一次，输出产物引用而不是把全文塞进任务快照。 */
    private ProductionResultVo generate(ProductionRunVo run, JsonNode input) {
        long projectId = run.bizId();
        // 非新闻研究包在专属写作证据闸落地前直接退稿，不把快照/知识条目套进新闻正文提示词。
        String sourceType = SourceType.normalize(input.path("sourceType").asString(SourceType.NEWS));
        if (!SourceType.isNews(sourceType)) {
            throw new HeronBusinessException(409, "article_v3_source_unsupported:" + sourceType,
                "该来源类型的正文写作证据闸尚未落地: " + sourceType);
        }
        long sourceArtifactId = input.path("sourceArtifactId").asLong(0);
        if (sourceArtifactId <= 0) throw new HeronBusinessException(409, "article_v3_research_missing", "缺少取证产物");
        long actor = input.path("ownerId").asLong(0);
        String html = new String(artifacts.read(sourceArtifactId), StandardCharsets.UTF_8);
        NewsArticleBody body = new NewsArticleBody(input.path("sourceUrl").asString(), LocalDateTime.now(ZoneOffset.UTC),
            html, input.path("sourceSha256").asString());
        ArticleAutoContent.Result draft = content.generate(input.path("title").asString(), body,
            input.path("selector").asString(), input.path("provider").asString(), text(input, "accountId"));
        if (draft.v2() == null) {
            throw new HeronBusinessException(409, "article_v3_compile_missing", "生成结果缺少 V2 编译账本");
        }
        long versionId = IdUtil.getSnowflakeNextId();
        long workId = IdUtil.getSnowflakeNextId();
        String snapshot = draft.article().toString();
        HeronArticleArtifact documentArtifact = artifacts.storeText(projectId, null, run.taskId(), versionId,
            "DOCUMENT", snapshot, "{\"schema\":\"" + ArticleDocument.SCHEMA + "\"}", actor);
        HeronArticleArtifact planArtifact = artifacts.storeText(projectId, null, run.taskId(), versionId,
            "PLAN", draft.qualityReport().path("brief").toString(), "{\"schema\":\"" + ArticlePlan.SCHEMA + "\"}", actor);
        HeronArticleArtifact qualityArtifact = artifacts.storeText(projectId, null, run.taskId(), versionId,
            "QUALITY", draft.qualityReport().toString(), "{\"schema\":\"heron-article-quality/1\"}", actor);
        HeronArticleArtifact snapshotArtifact = artifacts.storeText(projectId, null, run.taskId(), versionId,
            "EVIDENCE_SNAPSHOT", draft.v2().snapshotJson().toString(),
            "{\"segmenterVersion\":\"article-v3\"}", actor);
        HeronArticleArtifact auditArtifact = artifacts.storeText(projectId, null, run.taskId(), versionId,
            "REVIEW", draft.v2().auditJson().toString(), "{\"schema\":\"article-v2-audit\"}", actor);
        ArticleQualityReviewService.Result semantic = qualityReview.review(run, draft.v2().document(),
            draft.v2().ledger(), draft.v2().snapshot());
        HeronArticleArtifact semanticArtifact = artifacts.storeText(projectId, null, run.taskId(), versionId,
            "SEMANTIC", semantic.json().toString(), "{\"schema\":\"" + ArticleQualityReviewService.SCHEMA + "\"}", actor);

        ObjectNode out = JSON.createObjectNode();
        out.put("versionId", versionId).put("workId", workId).put("title", input.path("title").asString())
            .put("accountId", text(input, "accountId")).put("sourceUrl", input.path("sourceUrl").asString())
            .put("sourceArtifactId", sourceArtifactId).put("documentArtifactId", documentArtifact.getId())
            .put("planArtifactId", planArtifact.getId()).put("qualityArtifactId", qualityArtifact.getId())
            .put("snapshotArtifactId", snapshotArtifact.getId()).put("auditArtifactId", auditArtifact.getId())
            .put("semanticArtifactId", semanticArtifact.getId())
            .put("semanticAvailable", semantic.available())
            .put("semanticFactPass", semantic.factPass())
            .put("semanticEditorialPass", semantic.editorialPass())
            .put("contentSha256", DigestUtil.sha256Hex(snapshot.getBytes(StandardCharsets.UTF_8)))
            .put("authorIdentity", draft.authorIdentity())
            .put("reviewQuote", draft.reviewQuote())
            .put("gatePass", draft.v2().pass());
        ObjectNode picks = out.putObject("picks");
        draft.picks().forEach((slot, pick) -> picks.putObject(slot).put("provider", pick.provider()).put("id", pick.id()));
        log.info("图文 V3 生成完成 projectId={} taskId={} versionId={} gatePass={}",
            projectId, run.taskId(), versionId, draft.v2().pass());
        return result(out);
    }

    /**
     * 组装：创建唯一 Version，写证据/视觉/审稿账本，构建冻结包。
     *
     * <p>versionId 来自上游输出；重复执行组装会按同一 ID 复用已有版本，不会生成第二份。
     */
    protected ProductionResultVo assemble(ProductionRunVo run, JsonNode input) {
        long projectId = run.bizId();
        long versionId = input.path("versionId").asLong(0);
        long workId = input.path("workId").asLong(0);
        long actor = input.path("ownerId").asLong(0);
        if (versionId <= 0 || workId <= 0) throw new HeronBusinessException(409, "article_v3_assemble_ref", "缺少版本引用");
        HeronArticleProject project = projectMapper.selectById(projectId);
        if (project == null) throw new HeronBusinessException(404, "article_project_not_found", "图文项目不存在");

        JsonNode article = readArtifactJson(input.path("documentArtifactId").asLong(0), "成稿");
        JsonNode plan = readArtifactJson(input.path("planArtifactId").asLong(0), "策划");
        ArticlePlan planSnapshot = ArticlePlan.fromLegacy(plan);
        JsonNode quality = readArtifactJson(input.path("qualityArtifactId").asLong(0), "质量报告");
        JsonNode snapshotJson = readArtifactJson(input.path("snapshotArtifactId").asLong(0), "证据快照");
        JsonNode auditJson = readArtifactJson(input.path("auditArtifactId").asLong(0), "V2 审计");
        long semanticArtifactId = input.path("semanticArtifactId").asLong(0);
        JsonNode semantic = semanticArtifactId > 0 ? readArtifactJson(semanticArtifactId, "独立复核")
            : JSON.createObjectNode().put("available", false).put("reason", "semantic_artifact_missing");
        ArticleDocument document = ArticleDocument.fromLegacy(article);
        ArticleV2Compiler.Compiled compiled = ArticleV2Compiler.Compiled.restore(document, snapshotJson,
            auditJson.path("claims"), auditJson);

        HeronArticleWork work = works.selectById(workId);
        if (work == null) {
            work = new HeronArticleWork();
            work.setId(workId);
            work.setProjectId(projectId);
            work.setOwnerId(actor);
            String workTitle = input.path("title").asString("");
            // heron_article_work.candidate_title 是旧表 200 字符列；项目标题允许 300，工作单必须截断保存。
            work.setCandidateTitle(workTitle.length() > 200 ? workTitle.substring(0, 200) : workTitle);
            work.setLatestVersionId(versionId);
            work.setCreateBy(actor);
            work.setUpdateBy(actor);
            work.setCreateTime(LocalDateTime.now(ZoneOffset.UTC));
            work.setUpdateTime(LocalDateTime.now(ZoneOffset.UTC));
            works.insert(work);
        }
        String authorIdentity = text(input, "authorIdentity");
        if (authorIdentity.isBlank()) {
            throw new HeronBusinessException(409, "article_v3_author_missing", "缺少生成阶段的作者身份");
        }
        HeronArticleVersion version = versions.selectById(versionId);
        if (version == null) {
            version = new HeronArticleVersion();
            version.setId(versionId);
            version.setWorkId(workId);
            version.setVersionNo(nextVersionNo(projectId));
            version.setContentSnapshot(article.toString());
            version.setContentSha256(input.path("contentSha256").asString());
            version.setAuthorIdentity(authorIdentity);
            version.setReviewStatus("pending");
            version.setProjectId(projectId);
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
            throw new HeronBusinessException(409, "article_v3_author_changed", "冻结版本作者身份不一致");
        }

        evidence.record(projectId, versionId, actor, compiled);
        // 版本、证据、审计与质量决策必须同事务：没有 audit 行的版本只能停在 NEEDS_REVIEW。
        audits.record(workId, versionId, actor, compiled);
        visuals.plan(projectId, versionId, document, planSnapshot, compiled.ledger(), actor);
        boolean semanticAvailable = semantic.path("available").asBoolean(false);
        boolean factPass = compiled.pass() && semanticAvailable
            && semantic.path("contradicted").asInt(1) == 0 && semantic.path("insufficient").asInt(1) == 0;
        boolean editorialPass = compiled.pass() && semanticAvailable
            && semantic.path("editorialPass").asBoolean(false);
        ObjectNode factIssues = JSON.createObjectNode().put("gate", compiled.gate().summary())
            .put("semanticAvailable", semanticAvailable);
        factIssues.set("semantic", semantic);
        reviews.submitModelReview(versionId, "FACT",
            semanticAvailable ? semantic.path("model").asString("") : null,
            factPass ? "PASS" : semanticAvailable ? "REJECT" : "UNCALIBRATED",
            factIssues, version.getContentSha256(), actor);
        ObjectNode editorialIssues = JSON.createObjectNode().put("quality", quality.path("summary").asString(""));
        editorialIssues.set("semanticEditorialIssues", semantic.path("editorialIssues"));
        reviews.submitModelReview(versionId, "EDITORIAL",
            semanticAvailable ? semantic.path("model").asString("") : null,
            editorialPass ? "PASS" : semanticAvailable ? "CHANGES_REQUESTED" : "UNCALIBRATED",
            editorialIssues, version.getContentSha256(), actor);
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
            .put("allReviewersIndependent", decision.allReviewersIndependent());
        log.info("图文 V3 组装完成 projectId={} taskId={} versionId={} bundleArtifactId={}",
            projectId, run.taskId(), versionId, bundle.getId());
        return result(out);
    }

    private int nextVersionNo(long projectId) {
        List<HeronArticleVersion> existing = versions.selectList(QueryBuilder.lambda(HeronArticleVersion.class)
            .eq(HeronArticleVersion::getProjectId, projectId).orderByDesc(HeronArticleVersion::getVersionNo)
            .last("LIMIT 1").build());
        return existing.isEmpty() || existing.getFirst().getVersionNo() == null ? 1 : existing.getFirst().getVersionNo() + 1;
    }

    private Map<String, ArticleBundleService.Selection> picks(JsonNode input, long projectId, long versionId) {
        Map<String, ArticleBundleService.Selection> picks = new LinkedHashMap<>();
        JsonNode node = input.path("picks");
        if (node.isObject()) {
            node.properties().forEach(entry -> picks.put(entry.getKey(), new ArticleBundleService.Selection(
                entry.getValue().path("provider").asString(), entry.getValue().path("id").asString())));
        }
        if (picks.isEmpty()) {
            // 纯文字稿没有配图槽位是合法的；真正的槽位缺失由 ArticleBundleService 的契约闸拦截。
            log.debug("图文 V3 组装没有配图选择 projectId={} versionId={}", projectId, versionId);
        }
        return picks;
    }

    private JsonNode readArtifactJson(long artifactId, String label) {
        if (artifactId <= 0) throw new HeronBusinessException(409, "article_v3_artifact_missing", "缺少" + label + "产物");
        try {
            return JSON.readTree(new String(artifacts.read(artifactId), StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            throw new HeronBusinessException(422, "article_v3_artifact_invalid", label + "产物不可读", e);
        }
    }

    private static ProductionResultVo result(ObjectNode out) {
        String json = out.toString();
        return new ProductionResultVo(List.of(), json, json);
    }

    private static JsonNode readObject(String json, String message) {
        if (json == null || json.isBlank()) throw new HeronBusinessException(409, "article_v3_input_missing", message);
        try {
            JsonNode node = JSON.readTree(json);
            if (!node.isObject()) throw new HeronBusinessException(422, "article_v3_input_invalid", message);
            return node;
        } catch (HeronBusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new HeronBusinessException(422, "article_v3_input_invalid", message, e);
        }
    }

    /**
     * RunTaskService 把直接上游按 nodeKey 包成 {@code {"research.fetch":"..."}}；
     * 图文节点只消费一个上游，剥到真正的阶段输出，避免把包装层当业务字段。
     */
    private static JsonNode unwrap(JsonNode input) {
        JsonNode current = input;
        for (int depth = 0; depth < 3 && current.isObject(); depth++) {
            String nested = null;
            int fields = 0;
            for (var entry : current.properties()) {
                fields++;
                if (entry.getValue().isString() && entry.getKey().contains(".")) nested = entry.getValue().asString();
            }
            if (fields != 1 || nested == null) return current;
            try {
                JsonNode parsed = JSON.readTree(nested);
                if (!parsed.isObject()) return current;
                current = parsed;
            } catch (RuntimeException e) {
                return current;
            }
        }
        return current;
    }

    private static String text(JsonNode input, String field) {
        return Objects.toString(input.path(field).asString(""), "").strip();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
