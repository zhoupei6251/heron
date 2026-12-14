package org.dromara.heron.article.pipeline;

import org.dromara.heron.article.quality.ArticleQualityGate;
import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.publish.ArticleSandboxPublisher;
import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.config.properties.ArticleQualityProperties;
import org.dromara.heron.config.properties.ArticleClaimProperties;
import org.dromara.heron.config.properties.ArticlePipelineProperties;
import org.dromara.heron.article.workbench.ArticleArtifactService;
import org.dromara.heron.article.workbench.ArticleEvidenceService;
import org.dromara.heron.article.workbench.ArticleProjectService;
import org.dromara.heron.article.workbench.ArticleQualityReviewService;
import org.dromara.heron.article.workbench.ArticleReviewService;
import org.dromara.heron.article.workbench.ArticleStageCacheService;
import org.dromara.heron.article.workbench.ArticleVisualService;
import org.dromara.heron.article.claim.ArticleDocument;
import org.dromara.heron.article.claim.ArticlePlan;
import org.dromara.heron.article.claim.ArticleClaimAuditService;
import org.dromara.heron.article.claim.ArticleClaimCompiler;
import org.dromara.heron.intake.profile.AccountProfileService;
import org.dromara.heron.intake.research.ArticleResearchPackage;
import org.dromara.heron.intake.research.ResearchFetchService;
import org.dromara.heron.intake.research.ResearchOutcome;
import org.dromara.heron.intake.research.SourceType;
import org.dromara.heron.intake.source.ArticleResearchBodyFetcher;
import org.dromara.heron.intake.topic.TopicFrozenSourceResolver;
import org.dromara.heron.domain.AccountProfileSnapshot;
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
import org.dromara.heron.persistence.mapper.HeronTopicReservationMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 图文 V3 阶段执行器。
 *
 * <p>过渡图 {@code article-v3/1} 保留 {@code research.fetch → content.generate → bundle.assemble}；
 * 新图 {@code article-v3/2} 拆成六个真实阶段：
 * {@code research.fetch → editorial.plan → draft.compose → visual.acquire → quality.audit → bundle.freeze}。
 *
 * <p>节点只通过直接上游的 output_snapshot 传递身份和产物引用，不传大对象；正文、计划、初稿、
 * 视觉候选、文档、证据和冻结包都在 {@link ArticleArtifactService} 中按 SHA 内容寻址。这样进程在
 * 任一节点退出后都能从任务输出恢复，不会重新生成第二个 Project/Version。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ArticleStageService {

    public static final String NODE_RESEARCH = "research.fetch";
    public static final String NODE_GENERATE = "content.generate";
    public static final String NODE_ASSEMBLE = "bundle.assemble";
    public static final String NODE_PLAN = "editorial.plan";
    public static final String NODE_DRAFT = "draft.compose";
    public static final String NODE_VISUAL = "visual.acquire";
    public static final String NODE_AUDIT = "quality.audit";
    private static final String AUDIT_CHECKPOINT = "quality.audit.content";
    public static final String NODE_FREEZE = "bundle.freeze";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ResearchFetchService researchFetch;
    private final ArticleResearchBodyFetcher sourceFetcher;
    private final ArticleAutoContent content;
    private final ArticleBundleService bundles;
    private final ArticleArtifactService artifacts;
    private final ArticleEvidenceService evidence;
    private final ArticleVisualService visuals;
    private final ArticleReviewService reviews;
    private final ArticleQualityReviewService qualityReview;
    private final ArticleProjectService projects;
    private final ArticleClaimAuditService audits;
    private final HeronArticleWorkMapper works;
    private final HeronArticleVersionMapper versions;
    private final HeronArticleProjectMapper projectMapper;
    private final HeronProductionTaskMapper productions;
    private final PlatformTransactionManager transactionManager;
    private final AccountProfileService accountProfiles;
    private final ArticleStageCacheService stageCache;
    private final ArticlePipelineProperties v3Policy;
    private final ArticleQualityProperties qualityPolicy;
    private final ArticleClaimProperties v2Policy;
    private final HeronTopicReservationMapper reservations;
    private final TopicFrozenSourceResolver frozenSources;

    public ProductionResultVo executeStage(ProductionRunVo run, String nodeKey, String inputJson) {
        JsonNode input = unwrap(readObject(inputJson, "阶段输入不是 JSON 对象"));
        return switch (nodeKey) {
            case NODE_RESEARCH -> research(run, input);
            case NODE_GENERATE -> generate(run, input);
            case NODE_ASSEMBLE -> inTransaction(() -> assemble(run, input));
            case NODE_PLAN -> plan(run, input);
            case NODE_DRAFT -> draft(run, input);
            case NODE_VISUAL -> visual(run, input);
            case NODE_AUDIT -> audit(run, input);
            case NODE_FREEZE -> inTransaction(() -> freeze(run, input));
            default -> throw new HeronBusinessException(400, "article_v3_stage_unknown", "未知图文阶段：" + nodeKey);
        };
    }

    private ProductionResultVo inTransaction(StageCall call) {
        // 组装/冻结是同一 Bean 内部调用，@Transactional 不会经过代理；这里显式开事务。
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> call.run()));
    }

    /**
     * 取证：按冻结 {@link org.dromara.heron.intake.research.ResearchRef} 选来源适配器。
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
            if (!"https".equals(URI.create(pkg.ref().url()).getScheme())) {
                throw new HeronBusinessException(409, "article_v3_source_url", "正文取证闸：来源没有 HTTPS 正文地址");
            }
        }

        String payload = pkg.bodyHtml() != null ? pkg.bodyHtml() : JSON.writeValueAsString(pkg);
        String artifactKind = SourceType.isNews(pkg.sourceType()) ? "RAW_SOURCE" : "RESEARCH_PACKAGE";
        HeronArticleArtifact raw = artifacts.storeText(projectId, null, run.taskId(), null, "RAW_SOURCE".equals(artifactKind)
                ? "RAW_SOURCE" : "RESEARCH_PACKAGE",
            payload, JSON.createObjectNode().put("sourceType", pkg.sourceType())
                .put("sourceSha256", pkg.contentHash()).toString(), actor);

        ArticleSourceCorpus corpus = null;
        HeronArticleArtifact corpusArtifact = null;
        HeronArticleArtifact briefArtifact = null;
        String briefJson = null;
        JsonNode brief = null;
        if (SourceType.isNews(pkg.sourceType())) {
            corpus = corpus(projectId, run.taskId(), actor, input, pkg, text(input, "selector"));
            corpusArtifact = artifacts.storeText(projectId, null, run.taskId(), null, "RESEARCH_CORPUS",
                corpus.toJson().toString(), JSON.createObjectNode()
                    .put("schema", ArticleSourceCorpus.SCHEMA)
                    .put("sourceCount", corpus.sourceCount())
                    .put("publisherCount", corpus.publisherCount())
                    .put("contentHash", corpus.contentHash()).toString(), actor);
            briefJson = content.researchBriefStage(corpus.text(), corpus.sourceCount());
            brief = JSON.readTree(briefJson);
            briefArtifact = artifacts.storeText(projectId, null, run.taskId(), null, "RESEARCH_BRIEF",
                briefJson, JSON.createObjectNode()
                    .put("sourceCount", corpus.sourceCount())
                    .put("confirmedFacts", brief.path("confirmed_facts").size())
                    .put("conflicts", brief.path("conflicts").size())
                    .put("promptVersion", ArticleAutoContent.RESEARCH_BRIEF_PROMPT_VERSION).toString(), actor);
        }

        ObjectNode out = base(input);
        out.put("title", pkg.title() != null ? pkg.title() : text(input, "title"));
        out.put("sourceType", pkg.sourceType());
        out.put("sourceUrl", pkg.ref().url());
        out.put("sourceSha256", pkg.contentHash());
        out.put("sourceArtifactId", raw.getId());
        out.put("fetchedAt", pkg.fetchedAt() == null ? "" : pkg.fetchedAt().toString());
        out.put("selector", text(input, "selector"));
        out.put("sourceId", input.path("sourceId").asLong(0));
        out.put("accountId", text(input, "accountId"));
        out.put("ownerId", actor);
        out.put("provider", text(input, "provider"));
        if (corpus != null && corpusArtifact != null) {
            out.put("corpusArtifactId", corpusArtifact.getId());
            out.put("corpusSha256", corpus.contentHash());
            out.put("sourceCount", corpus.sourceCount());
            out.put("publisherCount", corpus.publisherCount());
        }
        if (briefArtifact != null) {
            out.put("researchBriefArtifactId", briefArtifact.getId());
            out.put("researchBriefSha256", sha(briefJson));
            out.put("confirmedFactCount", brief.path("confirmed_facts").size());
            out.put("conflictCount", brief.path("conflicts").size());
        }
        out.set("researchRef", pkg.ref().toJson());
        log.info("图文 V3 取证完成 projectId={} taskId={} sourceType={} sourceArtifactId={} sourceCount={} publishers={}",
            projectId, run.taskId(), pkg.sourceType(), raw.getId(),
            corpus == null ? 1 : corpus.sourceCount(), corpus == null ? 1 : corpus.publisherCount());
        return result(out);
    }

    /**
     * 冻结研究语料：主来源 + 补充来源逐条抓取。
     *
     * <p>补充来源是“尽力而为”：抓不到、正文为空或超出上限只记录 FAILED/SKIPPED 与原因，
     * 不让整篇稿子因为第二个来源不可用而报废；但成功来源必须独立哈希并留 RAW_SOURCE 产物。
     */
    private ArticleSourceCorpus corpus(long projectId, long taskId, long actor, JsonNode input,
                                       ArticleResearchPackage pkg, String selector) {
        NewsArticleBody primary = new NewsArticleBody(pkg.ref().url(), pkg.fetchedAt(),
            pkg.bodyHtml(), pkg.contentHash());
        String primaryText = content.source(primary, ArticleResearchBodyFetcher.bodySelector(pkg.bodyHtml(), selector));
        List<ArticleSourceCorpus.Source> supplements = new ArrayList<>();
        for (JsonNode spec : input.path("supplementarySources")) {
            String url = spec.path("url").asString("").strip();
            String specSelector = spec.path("selector").asString("").strip();
            String publisher = spec.path("publisher").asString("").strip();
            if (url.isBlank() || specSelector.isBlank()) continue;
            try {
                NewsArticleBody body = sourceFetcher.fetch(URI.create(url), true, 12_000);
                String text = content.source(body, specSelector);
                if (text == null || text.isBlank()) {
                    supplements.add(new ArticleSourceCorpus.Source(url, publisher, specSelector,
                        body.htmlSha256(), null, "", "SKIPPED", "正文抽取为空"));
                    continue;
                }
                HeronArticleArtifact supplementary = artifacts.storeText(projectId, null, taskId, null, "RAW_SOURCE",
                    body.html(), JSON.createObjectNode().put("sourceType", pkg.sourceType())
                        .put("sourceSha256", body.htmlSha256()).put("supplementary", true).toString(), actor);
                supplements.add(new ArticleSourceCorpus.Source(url, publisher, specSelector,
                    body.htmlSha256(), String.valueOf(supplementary.getId()), text, "FETCHED", ""));
                log.info("图文补充来源已取证 url={} chars={}", url, text.length());
            } catch (HeronBusinessException e) {
                supplements.add(new ArticleSourceCorpus.Source(url, publisher, specSelector, "", null, "",
                    "FAILED", e.getCode()));
                log.warn("图文补充来源取证失败 url={} code={} reason={}", url, e.getCode(), e.getMessage());
            } catch (RuntimeException e) {
                supplements.add(new ArticleSourceCorpus.Source(url, publisher, specSelector, "", null, "",
                    "FAILED", e.getClass().getSimpleName()));
                log.warn("图文补充来源取证异常 url={} reason={}", url, e.toString());
            }
        }
        return new ArticleSourceCorpus(primary, primaryText, supplements, null);
    }

    /**
     * 策划：只做选题判断和编辑简报，不写稿、不搜图。
     *
     * <p>账号画像在这里按版本冻结；后续阶段只按版本回读，画像改版不会回改本次 Run。
     */
    private ProductionResultVo plan(ProductionRunVo run, JsonNode input) {
        long projectId = run.bizId();
        long actor = input.path("ownerId").asLong(0);
        requireNews(input);
        String title = input.path("title").asString("");
        String account = input.path("accountId").asString("");
        long sourceArtifactId = input.path("sourceArtifactId").asLong(0);

        AccountProfileSnapshot profile = profile(account, null);
        // 旧取证输出没有传格式；只在首次策划时回读原 Run 的冻结值，不覆盖已有 PLAN。
        ArticleFormatProfile format = format(text(input, "formatProfile").isBlank() && run.inputJson() != null
            && !run.inputJson().isBlank() ? readObject(run.inputJson(), "Run 冻结输入不可读") : input);
        String researchBrief = researchBrief(input);
        String inputHash = cacheInputHash(run, input);
        String configHash = configHash(NODE_PLAN, ArticleAutoContent.planPromptVersion(),
            ArticleAutoContent.MODEL, ArticleAutoContent.MODEL_PARAMS_VERSION,
            ArticleAutoContent.RESEARCH_BRIEF_PROMPT_VERSION,
            value(profile == null ? "" : profile.version()),
            value(profile == null ? "" : profile.contentHash()), format.contentHash(), v2PolicyFingerprint());
        Optional<ArticleStageCacheService.Hit> cached = stageCache.find(projectId, NODE_PLAN, inputHash, configHash);
        if (cached.isPresent()) {
            return result(cached.get().outputJson());
        }

        NewsArticleBody body = body(input, sourceArtifactId);
        String source = corpusText(input, body);
        ArticleAutoContent.PlanStage stage = content.planStage(title, source, researchBrief, account, profile, format);
        String payload = stage.plan().toString();
        ObjectNode metadata = JSON.createObjectNode()
            .put("schema", ArticlePlan.SCHEMA)
            .put("promptVersion", ArticleAutoContent.planPromptVersion())
            .put("model", ArticleAutoContent.MODEL)
            .put("formatProfile", format.id())
            .put("formatProfileVersion", format.version())
            .put("formatProfileHash", format.contentHash());
        if (profile != null) {
            metadata.put("accountProfileVersion", profile.version()).put("accountProfileHash", profile.contentHash());
        }
        HeronArticleArtifact artifact = artifacts.storeText(projectId, null, run.taskId(), null, "PLAN",
            payload, metadata.toString(), actor);

        ObjectNode out = base(input);
        out.put("planArtifactId", artifact.getId());
        out.put("planSha256", sha(payload));
        out.put("planPromptVersion", ArticleAutoContent.planPromptVersion());
        out.put("formatProfile", format.id());
        out.put("formatProfileVersion", format.version());
        out.put("formatProfileHash", format.contentHash());
        out.put("accountProfileVersion", profile == null ? "" : value(profile.version()));
        out.put("accountProfileHash", profile == null ? "" : value(profile.contentHash()));
        String json = out.toString();
        stageCache.put(projectId, NODE_PLAN, inputHash, configHash, artifact.getId(), json, actor);
        log.info("图文 V3 策划完成 projectId={} taskId={} planArtifactId={} profile={} format={}",
            projectId, run.taskId(), artifact.getId(), profile == null ? "none" : profile.version(), format.id());
        return result(json);
    }

    /** 初稿：按冻结计划写结构化正文，执行结构闸和定向修复；不做事实审核和选图。 */
    private ProductionResultVo draft(ProductionRunVo run, JsonNode input) {
        long projectId = run.bizId();
        long actor = input.path("ownerId").asLong(0);
        requireNews(input);
        long planArtifactId = input.path("planArtifactId").asLong(0);
        long sourceArtifactId = input.path("sourceArtifactId").asLong(0);
        String account = input.path("accountId").asString("");

        String inputHash = cacheInputHash(run, input);
        String configHash = configHash(NODE_DRAFT, ArticleAutoContent.draftPromptVersion(),
            ArticleAutoContent.MODEL, ArticleAutoContent.MODEL_PARAMS_VERSION,
            String.valueOf(content.repairRounds()), v2PolicyFingerprint(),
            input.path("accountProfileHash").asString(""), input.path("formatProfileHash").asString(""));
        Optional<ArticleStageCacheService.Hit> cached = stageCache.find(projectId, NODE_DRAFT, inputHash, configHash);
        if (cached.isPresent()) {
            return result(cached.get().outputJson());
        }

        JsonNode plan = readArtifactJson(planArtifactId, "策划");
        AccountProfileSnapshot profile = frozenProfile(account, input, plan);
        ArticleFormatProfile format = format(input);
        NewsArticleBody body = body(input, sourceArtifactId);
        String source = corpusText(input, body);
        ArticleAutoContent.PlanStage planned = new ArticleAutoContent.PlanStage(plan, profile, account,
            source, content.sourceForModel(source), format);

        JsonNode draft = content.draftStage(input.path("title").asString(""), body, planned);
        String payload = draft.toString();
        HeronArticleArtifact artifact = artifacts.storeText(projectId, null, run.taskId(), null, "DRAFT",
            payload, JSON.createObjectNode().put("promptVersion", ArticleAutoContent.draftPromptVersion())
                .put("model", ArticleAutoContent.MODEL).toString(), actor);

        ObjectNode out = base(input);
        out.put("draftArtifactId", artifact.getId());
        out.put("draftSha256", sha(payload));
        out.put("planArtifactId", planArtifactId);
        out.put("planSha256", value(input.path("planSha256").asString("")));
        out.put("draftPromptVersion", ArticleAutoContent.draftPromptVersion());
        out.put("accountProfileVersion", profile == null ? "" : value(profile.version()));
        out.put("accountProfileHash", profile == null ? "" : value(profile.contentHash()));
        String json = out.toString();
        stageCache.put(projectId, NODE_DRAFT, inputHash, configHash, artifact.getId(), json, actor);
        log.info("图文 V3 初稿完成 projectId={} taskId={} draftArtifactId={}",
            projectId, run.taskId(), artifact.getId());
        return result(json);
    }

    /** 视觉候选：按初稿 image_query 搜图并冻结候选清单；最终选图仍由审核阶段完成。 */
    private ProductionResultVo visual(ProductionRunVo run, JsonNode input) {
        long projectId = run.bizId();
        long actor = input.path("ownerId").asLong(0);
        long draftArtifactId = input.path("draftArtifactId").asLong(0);
        String provider = input.path("provider").asString("");
        String inputHash = cacheInputHash(run, input);
        String configHash = configHash(NODE_VISUAL, ArticleImageSources.VERSION, "visual-v1", provider);
        Optional<ArticleStageCacheService.Hit> cached = stageCache.find(projectId, NODE_VISUAL, inputHash, configHash);
        if (cached.isPresent()) {
            return result(cached.get().outputJson());
        }

        JsonNode draft = readArtifactJson(draftArtifactId, "初稿");
        Map<Integer, List<ArticleImageSources.Candidate>> offers = content.visualStage(draft, provider);
        String payload = offersJson(offers);
        HeronArticleArtifact artifact = artifacts.storeText(projectId, null, run.taskId(), null, "VISUAL",
            payload, JSON.createObjectNode().put("provider", provider).put("offerCount", offers.size()).toString(), actor);

        ObjectNode out = base(input);
        out.put("visualArtifactId", artifact.getId());
        out.put("visualSha256", sha(payload));
        out.put("offerCount", offers.size());
        out.put("draftArtifactId", draftArtifactId);
        out.put("draftSha256", value(input.path("draftSha256").asString("")));
        // 质量审核只依赖 visual.acquire，必须把策划谱系继续传下去，否则审核阶段无法定位 PLAN/DRAFT。
        out.put("planArtifactId", input.path("planArtifactId").asLong(0));
        out.put("planSha256", value(input.path("planSha256").asString("")));
        String json = out.toString();
        stageCache.put(projectId, NODE_VISUAL, inputHash, configHash, artifact.getId(), json, actor);
        log.info("图文 V3 视觉候选完成 projectId={} taskId={} visualArtifactId={} offers={}",
            projectId, run.taskId(), artifact.getId(), offers.size());
        return result(json);
    }

    /**
     * 质量审核：独立事实审核 + 编辑质量评分 + V2 编译 + 全量 Claim 语义复核。
     *
     * <p>同一初稿复用 visual.acquire 的候选；定向修复改动 image_query 时才重新搜图。
     */
    private ProductionResultVo audit(ProductionRunVo run, JsonNode input) {
        long projectId = run.bizId();
        long actor = input.path("ownerId").asLong(0);
        requireNews(input);
        String inputHash = cacheInputHash(run, input);
        ArticleFormatProfile format = format(input);
        String configHash = configHash(NODE_AUDIT, "complete-semantic-only/2", ArticleAutoContent.auditPromptVersion(),
            ArticleAutoContent.MODEL, ArticleAutoContent.MODEL_PARAMS_VERSION,
            String.valueOf(content.repairRounds()),
            ArticleQualityGate.fingerprint(format.limits(), format.gate()),
            ArticleClaimCompiler.VERSION, value(qualityPolicy.getReviewerModel()),
            value(qualityPolicy.getSemanticPromptVersion()), String.valueOf(qualityPolicy.getSemanticBatchSize()),
            String.valueOf(qualityPolicy.getSemanticBatchAttempts()),
            String.valueOf(qualityPolicy.getMaxSemanticClaims()), value(qualityPolicy.getPublishGateMode()),
            v2PolicyFingerprint(), input.path("accountProfileHash").asString(""),
            input.path("formatProfileHash").asString(""));
        Optional<ArticleStageCacheService.Hit> cached = stageCache.find(projectId, NODE_AUDIT, inputHash, configHash);
        if (cached.isPresent()) {
            return result(cached.get().outputJson());
        }

        // 独立复核失败时保留可重放的同 Run 内容检查点，但它不是完整审核结果。
        var checkpoint = stageCache.find(projectId, AUDIT_CHECKPOINT, inputHash, configHash);
        ObjectNode out;
        ArticleClaimCompiler.Compiled compiled;
        if (checkpoint.isPresent()) {
            out = (ObjectNode) readObject(checkpoint.get().outputJson(), "内容质审检查点不可读");
            JsonNode document = readArtifactJson(out.path("documentArtifactId").asLong(), "成稿");
            JsonNode snapshot = readArtifactJson(out.path("snapshotArtifactId").asLong(), "证据快照");
            JsonNode audit = readArtifactJson(out.path("auditArtifactId").asLong(), "V2 审计");
            if (!sha(document.toString()).equals(out.path("contentSha256").asString(""))
                || !sha(snapshot.toString()).equals(out.path("snapshotSha256").asString(""))
                || !sha(audit.toString()).equals(out.path("auditSha256").asString(""))) {
                throw new HeronBusinessException(409, "article_v3_audit_checkpoint_hash", "内容质审检查点：成稿、证据或 Claim 审计指纹不一致");
            }
            compiled = ArticleClaimCompiler.Compiled.restore(ArticleDocument.fromLegacy(document), snapshot, audit.path("claims"), audit);
        } else {
            var checked = auditContent(run, input);
            out = checked.output();
            compiled = checked.compiled();
            stageCache.put(projectId, AUDIT_CHECKPOINT, inputHash, configHash,
                out.path("documentArtifactId").asLong(), out.toString(), actor);
        }

        ArticleQualityReviewService.Result semantic = qualityReview.review(run, compiled.document(), compiled.ledger(), compiled.snapshot());
        String semanticJson = semantic.json().toString();
        HeronArticleArtifact semanticArtifact = artifacts.storeText(projectId, null, run.taskId(), null, "SEMANTIC",
            semanticJson, "{\"schema\":\"" + ArticleQualityReviewService.SCHEMA + "\"}", actor);
        if (semantic.failedBatches() > 0) {
            log.warn("图文独立复核批次失败 projectId={} taskId={} semanticArtifactId={} failedBatches={}",
                projectId, run.taskId(), semanticArtifact.getId(), semantic.failedBatches());
            throw new HeronBusinessException(503, "article_v3_semantic_retry_required", "独立语义复核闸："
                + semantic.failedBatches() + " 个批次未完成；复核记录 " + semanticArtifact.getId() + "，重试 quality.audit");
        }
        out.put("semanticArtifactId", semanticArtifact.getId());
        out.put("semanticSha256", sha(semanticJson));
        out.put("semanticStatus", semantic.json().path("status").asString("UNAVAILABLE"));
        out.put("semanticAvailable", semantic.available());
        out.put("semanticComplete", semantic.complete());
        out.put("semanticReviewedClaims", semantic.reviewedClaims());
        out.put("semanticExpectedClaims", semantic.expectedClaims());
        out.put("semanticBatchCount", semantic.batchCount());
        out.put("semanticFailedBatches", semantic.failedBatches());
        out.put("semanticFactPass", semantic.factPass());
        out.put("semanticEditorialPass", semantic.editorialPass());
        out.put("semanticContradicted", semantic.contradicted());
        out.put("semanticInsufficient", semantic.insufficient());
        String json = out.toString();
        if (semantic.available() && semantic.complete()) {
            stageCache.put(projectId, NODE_AUDIT, inputHash, configHash, out.path("documentArtifactId").asLong(), json, actor);
        }
        log.info("图文 V3 审核完成 projectId={} taskId={} gatePass={} semantic={}/{} complete={} batches={} failed={}",
            projectId, run.taskId(), compiled.pass(), semantic.reviewedClaims(), semantic.expectedClaims(),
            semantic.complete(), semantic.batchCount(), semantic.failedBatches());
        return result(json);
    }

    private record AuditContent(ObjectNode output, ArticleClaimCompiler.Compiled compiled) { }

    /** 完成作者侧审核和编译，留下与独立复核结果分离的内容检查点。 */
    private AuditContent auditContent(ProductionRunVo run, JsonNode input) {
        long projectId = run.bizId();
        long actor = input.path("ownerId").asLong(0);
        long planArtifactId = input.path("planArtifactId").asLong(0);
        long draftArtifactId = input.path("draftArtifactId").asLong(0);
        long visualArtifactId = input.path("visualArtifactId").asLong(0);
        long sourceArtifactId = input.path("sourceArtifactId").asLong(0);
        String account = input.path("accountId").asString("");
        String draftSha = value(input.path("draftSha256").asString(""));
        JsonNode plan = readArtifactJson(planArtifactId, "策划");
        JsonNode draft = readArtifactJson(draftArtifactId, "初稿");
        Map<Integer, List<ArticleImageSources.Candidate>> offers = readOffers(
            readArtifactJson(visualArtifactId, "视觉候选"));
        AccountProfileSnapshot profile = frozenProfile(account, input, plan);
        ArticleFormatProfile format = format(input);
        NewsArticleBody body = body(input, sourceArtifactId);
        ArticleSourceCorpus corpus = frozenCorpus(input);
        String source = corpus == null
            ? content.source(body, ArticleResearchBodyFetcher.bodySelector(body.html(), input.path("selector").asString("")))
            : corpus.text();
        List<String> frozenSources = corpus == null ? List.of(source) : corpus.sourceTexts();
        ArticleAutoContent.PlanStage planned = new ArticleAutoContent.PlanStage(plan, profile, account,
            source, content.sourceForModel(source), format);

        // 局部修订只写段落 text，段号、检索词和图源均未改变；冻结候选无需重新搜索。
        ArticleAutoContent.Result audited = content.auditStage(input.path("title").asString(""), body,
            planned, draft, offers, input.path("provider").asString(""), frozenSources);
        if (audited.v2() == null) {
            throw new HeronBusinessException(409, "article_v3_compile_missing", "生成结果缺少 V2 编译账本");
        }
        String documentJson = audited.article().toString();
        String qualityJson = audited.qualityReport().toString();
        String snapshotJson = audited.v2().snapshotJson().toString();
        String auditJson = audited.v2().auditJson().toString();
        HeronArticleArtifact documentArtifact = artifacts.storeText(projectId, null, run.taskId(), null, "DOCUMENT",
            documentJson, "{\"schema\":\"" + ArticleDocument.SCHEMA + "\"}", actor);
        HeronArticleArtifact qualityArtifact = artifacts.storeText(projectId, null, run.taskId(), null, "QUALITY",
            qualityJson, "{\"schema\":\"heron-article-quality/1\"}", actor);
        HeronArticleArtifact snapshotArtifact = artifacts.storeText(projectId, null, run.taskId(), null, "EVIDENCE_SNAPSHOT",
            snapshotJson, "{\"segmenterVersion\":\"article-v3\"}", actor);
        HeronArticleArtifact auditArtifact = artifacts.storeText(projectId, null, run.taskId(), null, "REVIEW",
            auditJson, "{\"schema\":\"article-v2-audit\"}", actor);

        ObjectNode out = base(input);
        out.put("planArtifactId", planArtifactId);
        out.put("planSha256", input.path("planSha256").asString(""));
        out.put("draftArtifactId", draftArtifactId);
        out.put("draftSha256", draftSha);
        out.put("visualArtifactId", visualArtifactId);
        out.put("visualSha256", input.path("visualSha256").asString(""));
        out.put("documentArtifactId", documentArtifact.getId());
        out.put("qualityArtifactId", qualityArtifact.getId());
        out.put("snapshotArtifactId", snapshotArtifact.getId());
        out.put("auditArtifactId", auditArtifact.getId());
        out.put("documentSha256", sha(documentJson));
        out.put("contentSha256", sha(documentJson));
        out.put("qualitySha256", sha(qualityJson));
        out.put("snapshotSha256", sha(snapshotJson));
        out.put("auditSha256", sha(auditJson));
        out.put("gatePass", audited.v2().pass());
        out.put("authorIdentity", audited.authorIdentity());
        out.put("reviewQuote", audited.reviewQuote());
        out.put("accountProfileVersion", profile == null ? "" : value(profile.version()));
        out.put("accountProfileHash", profile == null ? "" : value(profile.contentHash()));
        ObjectNode picks = out.putObject("picks");
        audited.picks().forEach((slot, pick) -> picks.putObject(slot)
            .put("provider", pick.provider()).put("id", pick.id()));
        return new AuditContent(out, audited.v2());
    }

    /** 冻结：生成新版本身份，写证据/审稿/视觉账本并构建 ZIP；重复执行按同一版本恢复。 */
    private ProductionResultVo freeze(ProductionRunVo run, JsonNode input) {
        HeronProductionTask task = lockTask(run.taskId());
        if (task.getVersionId() != null) {
            HeronArticleVersion existing = versions.selectById(task.getVersionId());
            if (existing != null) {
                log.info("图文 V3 冻结重试复用已有版本 projectId={} taskId={} versionId={}",
                    run.bizId(), run.taskId(), existing.getId());
                return existingFreeze(existing, run.taskId());
            }
            log.warn("图文 V3 冻结任务版本指针失效，重新创建 projectId={} taskId={} staleVersionId={}",
                run.bizId(), run.taskId(), task.getVersionId());
        }
        long versionId = IdUtil.getSnowflakeNextId();
        long workId = IdUtil.getSnowflakeNextId();
        ObjectNode frozen = ((ObjectNode) input).deepCopy();
        frozen.put("versionId", versionId).put("workId", workId);
        log.info("图文 V3 冻结开始 projectId={} taskId={} versionId={} workId={}",
            run.bizId(), run.taskId(), versionId, workId);
        return persist(run, frozen, versionId, workId);
    }

    /** 锁住执行任务，让同一任务的并发冻结串行；拿到锁后读取的 versionId 才是最新回执。 */
    private HeronProductionTask lockTask(long taskId) {
        HeronProductionTask task = productions.selectOne(QueryBuilder.lambda(HeronProductionTask.class)
            .eq(HeronProductionTask::getId, taskId).last("FOR UPDATE").build());
        if (task == null) {
            throw new HeronBusinessException(404, "article_v3_task_not_found", "图文执行任务不存在：" + taskId);
        }
        return task;
    }

    /** 已提交版本只复用经过字节校验的原冻结包，不重组包，也不返回空包成功。 */
    private ProductionResultVo existingFreeze(HeronArticleVersion version, long taskId) {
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
    private JsonNode latestJson(long versionId, String kind) {
        HeronArticleArtifact artifact = artifacts.latest(versionId, kind);
        if (artifact == null) return null;
        try {
            return JSON.readTree(new String(artifacts.read(artifact.getId()), StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            log.warn("图文 V3 冻结恢复读取产物失败 versionId={} kind={} artifactId={}",
                versionId, kind, artifact.getId());
            return null;
        }
    }

    /** 生成：过渡图 v1 的一次性生成阶段；新图不再使用。 */
    private ProductionResultVo generate(ProductionRunVo run, JsonNode input) {
        long projectId = run.bizId();
        String sourceType = SourceType.normalize(input.path("sourceType").asString(SourceType.NEWS));
        if (!SourceType.isNews(sourceType)) {
            throw new HeronBusinessException(409, "article_v3_source_unsupported:" + sourceType,
                "该来源类型的正文写作证据闸尚未落地: " + sourceType);
        }
        long sourceArtifactId = input.path("sourceArtifactId").asLong(0);
        if (sourceArtifactId <= 0) throw new HeronBusinessException(409, "article_v3_research_missing", "缺少取证产物");
        long actor = input.path("ownerId").asLong(0);
        NewsArticleBody body = body(input, sourceArtifactId);
        ArticleAutoContent.Result draft = content.generate(input.path("title").asString(), body,
            ArticleResearchBodyFetcher.bodySelector(body.html(), input.path("selector").asString()),
            input.path("provider").asString(), text(input, "accountId"));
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
            .put("semanticStatus", semantic.json().path("status").asString("UNAVAILABLE"))
            .put("semanticAvailable", semantic.available()).put("semanticComplete", semantic.complete())
            .put("semanticReviewedClaims", semantic.reviewedClaims())
            .put("semanticExpectedClaims", semantic.expectedClaims())
            .put("semanticBatchCount", semantic.batchCount()).put("semanticFailedBatches", semantic.failedBatches())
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

    /** 组装：过渡图 v1 的冻结阶段；新图由 bundle.freeze 走同一持久化实现。 */
    private ProductionResultVo assemble(ProductionRunVo run, JsonNode input) {
        long versionId = input.path("versionId").asLong(0);
        long workId = input.path("workId").asLong(0);
        if (versionId <= 0 || workId <= 0) throw new HeronBusinessException(409, "article_v3_assemble_ref", "缺少版本引用");
        return persist(run, input, versionId, workId);
    }

    /**
     * 版本冻结的唯一持久化实现：创建（或复用）Work/Version，写证据、审计、视觉、审稿和 ZIP。
     *
     * <p>versionId 由调用方提供；重复执行冻结阶段会按同一 ID 复用已有版本，不会生成第二份。
     */
    private ProductionResultVo persist(ProductionRunVo run, JsonNode input, long versionId, long workId) {
        long projectId = run.bizId();
        long actor = input.path("ownerId").asLong(0);
        // 项目行锁把同一项目的版本号分配串行化，避免 nextVersionNo 并发撞唯一键。
        HeronArticleProject project = projectMapper.selectOne(QueryBuilder.lambda(HeronArticleProject.class)
            .eq(HeronArticleProject::getId, projectId).last("FOR UPDATE").build());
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
            throw new HeronBusinessException(409, "article_v3_author_missing", "缺少生成阶段的作者身份");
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
        if (!Objects.equals(contentSha, version.getContentSha256())) {
            throw new HeronBusinessException(409, "article_v3_version_conflict",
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
        boolean editorialPass = compiled.pass() && semanticAvailable && semanticComplete
            && semantic.path("editorialPass").asBoolean(false);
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
        log.info("图文 V3 冻结完成 projectId={} taskId={} versionId={} bundleArtifactId={} finalStatus={}",
            projectId, run.taskId(), versionId, bundle.getId(), decision.finalStatus());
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

    /** 仅把与选题冻结快照逐项匹配的来源写给沙箱灰度，不能把请求填的 sourceId 当准入证据。 */
    private String sandboxSourceEvidence(ProductionRunVo run, HeronArticleProject project, JsonNode research) {
        if (project.getTopicReservationId() == null || project.getTopicId() == null) return null;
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

    private NewsArticleBody body(JsonNode input, long sourceArtifactId) {
        if (sourceArtifactId <= 0) {
            throw new HeronBusinessException(409, "article_v3_research_missing", "缺少取证产物");
        }
        String html = new String(artifacts.read(sourceArtifactId), StandardCharsets.UTF_8);
        LocalDateTime fetchedAt = LocalDateTime.now(ZoneOffset.UTC);
        String frozen = input.path("fetchedAt").asString("");
        if (!frozen.isBlank()) {
            try {
                fetchedAt = LocalDateTime.parse(frozen);
            } catch (RuntimeException ignored) {
                // 历史 Run 没有可解析的取证时间时按当前时间继续，正文 SHA 仍是唯一事实边界。
            }
        }
        return new NewsArticleBody(input.path("sourceUrl").asString(), fetchedAt, html,
            input.path("sourceSha256").asString());
    }

    /**
     * 写作语料：有冻结语料读语料（可能含补充来源），没有则从主来源正文抽取。
     * 旧 Run 没有 corpusArtifactId 时行为与历史单来源完全一致。
     */
    private String corpusText(JsonNode input, NewsArticleBody body) {
        ArticleSourceCorpus corpus = frozenCorpus(input);
        return corpus == null
            ? content.source(body, ArticleResearchBodyFetcher.bodySelector(body.html(), input.path("selector").asString("")))
            : corpus.text();
    }

    private ArticleSourceCorpus frozenCorpus(JsonNode input) {
        long corpusArtifactId = input.path("corpusArtifactId").asLong(0);
        if (corpusArtifactId <= 0) return null;
        String json = new String(artifacts.read(corpusArtifactId), StandardCharsets.UTF_8);
        return ArticleSourceCorpus.read(json);
    }

    /** 读取冻结研究简报；旧 Run 没有简报时返回空串，计划阶段按单来源语料继续。 */
    private String researchBrief(JsonNode input) {
        long artifactId = input.path("researchBriefArtifactId").asLong(0);
        if (artifactId <= 0) return "";
        String json = new String(artifacts.read(artifactId), StandardCharsets.UTF_8);
        return org.dromara.heron.intake.research.ArticleResearchBrief
            .read(json, Math.max(1, input.path("sourceCount").asInt(1))).promptText();
    }

    /** 缓存整个阶段输出，含归属于本 Run 和上游的产物 ID，不能只按内容哈希跨 Run 复用。 */
    private static String cacheInputHash(ProductionRunVo run, JsonNode input) {
        return sha("run-lineage/1|" + run.taskId() + "|" + input.toString());
    }

    /** 旧视觉输出漏传画像；用冻结 PLAN 补齐，不读取 ACTIVE。 */
    private AccountProfileSnapshot frozenProfile(String account, JsonNode input, JsonNode plan) {
        String version = text(input, "accountProfileVersion");
        String expected = text(input, "accountProfileHash");
        if (version.isBlank()) version = text(plan, "account_profile_version");
        if (expected.isBlank()) expected = text(plan, "account_profile_hash");
        AccountProfileSnapshot snapshot = profile(account, version);
        if (!expected.isBlank() && (snapshot == null || !expected.equals(snapshot.contentHash()))) {
            throw new HeronBusinessException(409, "article_v3_profile_drift",
                "账号画像与 Run 冻结指纹不一致：" + account + "@" + version);
        }
        return snapshot;
    }

    private AccountProfileSnapshot profile(String account, String version) {
        if (account == null || account.isBlank()) return null;
        if (version != null && version.isBlank()) {
            // 策划阶段没有冻结画像时，后续阶段也不能临时读取 ACTIVE 版本。
            return null;
        }
        AccountProfileSnapshot snapshot = version == null
            ? accountProfiles.resolveActive(account) : accountProfiles.resolve(account, version);
        if (snapshot == null && version != null) {
            throw new HeronBusinessException(409, "article_v3_profile_missing",
                "冻结账号画像不存在，不能按当前画像重写：" + account + "@" + version);
        }
        return snapshot;
    }

    /**
     * 按 Run 冻结的格式档案执行；哈希对不上说明代码里的档案被改过而 Run 仍指向旧版本，
     * 这时必须停，不能悄悄按新档案重写同一篇稿子。
     */
    private static ArticleFormatProfile format(JsonNode input) {
        ArticleFormatProfile format = ArticleFormatProfile.resolve(input.path("formatProfile").asString(""));
        String expected = input.path("formatProfileHash").asString("");
        if (!expected.isBlank() && !expected.equals(format.contentHash())) {
            throw new HeronBusinessException(409, "article_v3_format_drift",
                "文章格式档案与 Run 冻结版本不一致：" + format.id());
        }
        return format;
    }

    private void requireNews(JsonNode input) {
        String sourceType = SourceType.normalize(input.path("sourceType").asString(SourceType.NEWS));
        if (!SourceType.isNews(sourceType)) {
            throw new HeronBusinessException(409, "article_v3_source_unsupported:" + sourceType,
                "该来源类型的正文写作证据闸尚未落地: " + sourceType);
        }
    }

    private JsonNode readArtifactJson(long artifactId, String label) {
        if (artifactId <= 0) throw new HeronBusinessException(409, "article_v3_artifact_missing", "缺少" + label + "产物");
        try {
            return JSON.readTree(new String(artifacts.read(artifactId), StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            throw new HeronBusinessException(422, "article_v3_artifact_invalid", label + "产物不可读", e);
        }
    }

    private static String offersJson(Map<Integer, List<ArticleImageSources.Candidate>> offers) {
        ObjectNode root = JSON.createObjectNode();
        ObjectNode rows = root.putObject("offers");
        offers.forEach((paragraph, candidates) -> {
            ArrayNode array = rows.putArray(Integer.toString(paragraph));
            for (ArticleImageSources.Candidate candidate : candidates) {
                array.addObject().put("provider", candidate.provider()).put("id", candidate.id())
                    .put("title", candidate.title()).put("creator", candidate.creator())
                    .put("license", candidate.license())
                    .put("sourcePage", candidate.sourcePage() == null ? "" : candidate.sourcePage().toString());
            }
        });
        return root.toString();
    }

    private static Map<Integer, List<ArticleImageSources.Candidate>> readOffers(JsonNode node) {
        Map<Integer, List<ArticleImageSources.Candidate>> offers = new LinkedHashMap<>();
        JsonNode rows = node.path("offers");
        if (!rows.isObject()) return offers;
        rows.properties().forEach(entry -> {
            List<ArticleImageSources.Candidate> candidates = new java.util.ArrayList<>();
            for (JsonNode item : entry.getValue()) {
                candidates.add(new ArticleImageSources.Candidate(item.path("provider").asString(""),
                    item.path("id").asString(""), item.path("title").asString(""),
                    item.path("creator").asString(""), item.path("license").asString(""),
                    uri(item.path("sourcePage").asString(""))));
            }
            int paragraph;
            try {
                paragraph = Integer.parseInt(entry.getKey());
            } catch (NumberFormatException e) {
                return;
            }
            offers.put(paragraph, List.copyOf(candidates));
        });
        return offers;
    }

    private static URI uri(String value) {
        try {
            return value == null || value.isBlank() ? null : URI.create(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private String configHash(String stage, String... parts) {
        StringBuilder builder = new StringBuilder(v3Policy == null
            ? "article-v3-stage-cache/2" : value(v3Policy.getStageCacheSchemaVersion()))
            .append('|').append(stage)
            .append("|graph=").append(v3Policy == null ? "" : v3Policy.getGraphVersion());
        for (String part : parts) {
            builder.append('|').append(value(part));
        }
        return sha(builder.toString());
    }

    private String v2PolicyFingerprint() {
        if (v2Policy == null) return "default";
        return v2Policy.getMinBodyChars() + "-" + v2Policy.getMaxBodyChars() + ":"
            + v2Policy.getMinTitleChars() + "-" + v2Policy.getMaxTitleChars() + ":"
            + v2Policy.getMinSourceChars() + ":" + v2Policy.getMaxModelSourceChars();
    }

    private static ObjectNode base(JsonNode input) {
        ObjectNode out = JSON.createObjectNode();
        for (String field : List.of("title", "sourceType", "sourceUrl", "sourceSha256", "sourceArtifactId",
            "fetchedAt", "selector", "sourceId", "accountId", "ownerId", "provider",
            "formatProfile", "formatProfileVersion", "formatProfileHash", "accountProfileVersion", "accountProfileHash",
            "corpusArtifactId", "corpusSha256", "sourceCount", "publisherCount",
            "researchBriefArtifactId", "researchBriefSha256", "confirmedFactCount", "conflictCount")) {
            JsonNode value = input.path(field);
            if (value.isNumber()) out.set(field, value);
            else out.put(field, value.asString(""));
        }
        if (input.has("researchRef")) out.set("researchRef", input.path("researchRef"));
        return out;
    }

    private static ProductionResultVo result(ObjectNode out) {
        String json = out.toString();
        return new ProductionResultVo(List.of(), json, json);
    }

    private static ProductionResultVo result(String json) {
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

    private static String value(String value) {
        return value == null ? "" : value;
    }

    private static String sha(String value) {
        return DigestUtil.sha256Hex(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    @FunctionalInterface
    private interface StageCall {
        ProductionResultVo run();
    }
}
