package org.dromara.heron.article.pipeline;
import cn.hutool.core.util.IdUtil;
import cn.hutool.crypto.digest.DigestUtil;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.article.claim.ArticleClaimCompiler;
import org.dromara.heron.article.claim.ArticleDocument;
import org.dromara.heron.article.claim.ArticlePlan;
import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.article.image.IllustrationSource;
import org.dromara.heron.article.image.VisualImageSource;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.quality.ArticleGateVerdict;
import org.dromara.heron.article.quality.ArticleQualityGate;
import org.dromara.heron.article.strategy.ArticleTopicStrategy;
import org.dromara.heron.article.workbench.ArticleArtifactService;
import org.dromara.heron.article.workbench.ArticleQualityReviewService;
import org.dromara.heron.article.workbench.ArticleStageCacheService;
import org.dromara.heron.config.properties.ArticleClaimProperties;
import org.dromara.heron.config.properties.ArticlePipelineProperties;
import org.dromara.heron.config.properties.ArticleQualityProperties;
import org.dromara.heron.domain.AccountProfileSnapshot;
import org.dromara.heron.domain.HeronArticleArtifact;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.intake.profile.AccountProfileService;
import org.dromara.heron.intake.research.ArticleResearchPackage;
import org.dromara.heron.intake.research.ResearchFetchService;
import org.dromara.heron.intake.research.ResearchOutcome;
import org.dromara.heron.intake.research.SourceType;
import org.dromara.heron.intake.source.ArticleResearchBodyFetcher;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import static org.dromara.heron.article.pipeline.ArticleStageService.NODE_PLAN;
import static org.dromara.heron.article.pipeline.ArticleStageService.NODE_DRAFT;
import static org.dromara.heron.article.pipeline.ArticleStageService.NODE_VISUAL;
import static org.dromara.heron.article.pipeline.ArticleStageService.NODE_AUDIT;
import static org.dromara.heron.article.pipeline.ArticleStageService.AUDIT_CHECKPOINT;

/**
 * 六个业务阶段的实现：取证、策划、初稿、视觉候选、质量审核与旧版一次性生成。
 */
@Slf4j(topic = "org.dromara.heron.article.pipeline.ArticleStageService")
final class ArticleStageNodes extends ArticleStageSupport {

    /** 审核最佳候选恢复键与审稿复用键（article_stage_cache.stage_key）。 */
    static final String AUDIT_CANDIDATE = "quality.audit.candidate";
    static final String AUDIT_REVIEW_CACHE = "quality.audit.review";

    private final ResearchFetchService researchFetch;
    private final ArticleResearchBodyFetcher sourceFetcher;
    private final ArticleStageCacheService stageCache;
    private final ArticleQualityReviewService qualityReview;
    private final ArticleQualityProperties qualityPolicy;

    ArticleStageNodes(ResearchFetchService researchFetch, ArticleResearchBodyFetcher sourceFetcher,
                      ArticleAutoContent content, ArticleArtifactService artifacts,
                      ArticleStageCacheService stageCache, AccountProfileService accountProfiles,
                      ArticlePipelineProperties pipelinePolicy, ArticleClaimProperties claimPolicy,
                      ArticleQualityReviewService qualityReview, ArticleQualityProperties qualityPolicy) {
        super(content, artifacts, accountProfiles, pipelinePolicy, claimPolicy);
        this.researchFetch=researchFetch; this.sourceFetcher=sourceFetcher;
        this.stageCache=stageCache; this.qualityReview=qualityReview; this.qualityPolicy=qualityPolicy;
    }

    /**
     * 取证：按冻结 {@link org.dromara.heron.intake.research.ResearchRef} 选来源适配器。
     * 只有新闻适配器会抓一次正文并冻结为 RAW_SOURCE；数据集/趋势/知识包读既有快照或本地包，
     * 不发起 HTML 网页抓取。后续节点不得再读实时网页。
     */
    ProductionResultVo research(ProductionRunVo run, JsonNode input) {
        long projectId = run.bizId();
        if (input.has("rework")) {
            JsonNode frozen = input.path("rework");
            boolean news = SourceType.isNews(SourceType.normalize(frozen.path("sourceType").asString(SourceType.NEWS)));
            verifyReworkArtifact(projectId, frozen, "source", news ? "RAW_SOURCE" : "RESEARCH_PACKAGE");
            verifyReworkArtifact(projectId, frozen, "plan", "PLAN");
            verifyReworkArtifact(projectId, frozen, "draft", "DRAFT");
            verifyReworkArtifact(projectId, frozen, "visual", "VISUAL");
            if (frozen.path("corpusArtifactId").asLong(0) > 0) {
                verifyReworkArtifact(projectId, frozen, "corpus", "RESEARCH_CORPUS");
            }
            if (frozen.path("researchBriefArtifactId").asLong(0) > 0) {
                verifyReworkArtifact(projectId, frozen, "researchBrief", "RESEARCH_BRIEF");
            }
            return result(frozen.toString());
        }
        JsonNode resumedResearch = resumedOutput(input, "research.fetch");
        if (resumedResearch != null) {
            verifyResearchResume(projectId, resumedResearch);
            log.info("图文取证复用冻结产物 projectId={} taskId={} corpusArtifactId={} researchBriefArtifactId={}",
                projectId, run.taskId(), resumedResearch.path("corpusArtifactId").asLong(0),
                resumedResearch.path("researchBriefArtifactId").asLong(0));
            ObjectNode out = (ObjectNode) resumedResearch.deepCopy();
            carryResume(input, out);
            return result(out.toString());
        }
        long actor = input.path("ownerId").asLong(input.path("actorId").asLong(0));
        ResearchOutcome outcome = researchFetch.fetchFromInput(input);
        ArticleResearchPackage pkg = outcome.pkg();

        if (SourceType.isNews(pkg.sourceType())) {
            String selector = text(input, "selector");
            if (text(input, "title").isBlank() || pkg.ref().url() == null || selector.isBlank()) {
                throw new HeronBusinessException(400, "article_research_input", "取证缺少 title/url/selector");
            }
            if (!pkg.newsBodyReadable()) {
                throw new HeronBusinessException(409, "article_source_empty", "正文取证为空");
            }
            if (!"https".equals(URI.create(pkg.ref().url()).getScheme())) {
                throw new HeronBusinessException(409, "article_source_url", "正文取证闸：来源没有 HTTPS 正文地址");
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
        } else {
            ArticleEvidenceText.Rendered rendered = ArticleEvidenceText.render(pkg);
            LocalDateTime fetchedAt = pkg.fetchedAt() != null ? pkg.fetchedAt() : LocalDateTime.now(ZoneOffset.UTC);
            corpus = ArticleSourceCorpus.single(rendered.body(fetchedAt), rendered.text());
            corpusArtifact = artifacts.storeText(projectId, null, run.taskId(), null, "RESEARCH_CORPUS",
                corpus.toJson().toString(), JSON.createObjectNode()
                    .put("schema", ArticleSourceCorpus.SCHEMA)
                    .put("sourceCount", 1)
                    .put("publisherCount", 1)
                    .put("contentHash", corpus.contentHash()).toString(), actor);
            briefJson = rendered.brief();
            brief = JSON.readTree(briefJson);
            briefArtifact = artifacts.storeText(projectId, null, run.taskId(), null, "RESEARCH_BRIEF",
                briefJson, JSON.createObjectNode()
                    .put("sourceCount", 1)
                    .put("confirmedFacts", brief.path("confirmed_facts").size())
                    .put("conflicts", brief.path("conflicts").size())
                    .put("evidenceBrief", true).toString(), actor);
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
        out.put("knowledgeProvider", text(input, "knowledgeProvider"));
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
        log.info("图文取证完成 projectId={} taskId={} sourceType={} sourceArtifactId={} sourceCount={} publishers={}",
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
    ArticleSourceCorpus corpus(long projectId, long taskId, long actor, JsonNode input,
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
    ProductionResultVo plan(ProductionRunVo run, JsonNode input) {
        if (input.has("revisedParagraphs")) return result(input.toString());
        long projectId = run.bizId();
        JsonNode resumedPlan = resumedOutput(input, "editorial.plan");
        if (resumedPlan != null) {
            verifyPlanResume(projectId, resumedPlan);
            log.info("图文策划复用冻结产物 projectId={} taskId={} planArtifactId={} planSha={}",
                projectId, run.taskId(), resumedPlan.path("planArtifactId").asLong(0),
                shortened(resumedPlan.path("planSha256").asString("")));
            ObjectNode out = (ObjectNode) resumedPlan.deepCopy();
            carryResume(input, out);
            return result(out.toString());
        }
        long actor = input.path("ownerId").asLong(0);
        String title = input.path("title").asString("");
        String account = input.path("accountId").asString("");
        long sourceArtifactId = input.path("sourceArtifactId").asLong(0);

        AccountProfileSnapshot profile = profile(account, null);
        // 旧取证输出没有传格式；只在首次策划时回读原 Run 的冻结值，不覆盖已有 PLAN。
        ArticleFormatProfile format = format(text(input, "formatProfile").isBlank() && run.inputJson() != null
            && !run.inputJson().isBlank() ? readObject(run.inputJson(), "Run 冻结输入不可读") : input);
        String researchBrief = researchBrief(input);
        String topic = text(input, "topic");
        ArticleTopicStrategy topicStrategy = topic.isBlank() ? null : ArticleTopicStrategy.require(topic);
        String inputHash = cacheInputHash(run, input);
        String configHash = configHash(NODE_PLAN, ArticleAutoContent.planPromptVersion(),
            ArticlePrompts.styleCatalogVersion(),
            ArticleAutoContent.MODEL, ArticleAutoContent.MODEL_PARAMS_VERSION,
            ArticleAutoContent.RESEARCH_BRIEF_PROMPT_VERSION,
            value(profile == null ? "" : profile.version()),
            value(profile == null ? "" : profile.contentHash()), format.contentHash(),
            topicStrategy == null ? "" : topicStrategy.id(), claimPolicyFingerprint());
        Optional<ArticleStageCacheService.Hit> cached = stageCache.find(projectId, NODE_PLAN, inputHash, configHash);
        if (cached.isPresent()) {
            return result(cached.get().outputJson());
        }

        NewsArticleBody body = evidenceBody(input, sourceArtifactId);
        String source = corpusText(input, body);
        // 人工一句话意图只在建 Run 时冻结一次，跟着策划走；语料与闸不因它放宽。
        String intent = text(input, "intent");
        Map<String, Integer> recentVisualDirections = recentVisualDirections();
        ArticleAutoContent.PlanStage stage = content.planStage(title, source, researchBrief, intent, account,
            profile, format, topicStrategy, recentVisualDirections);
        String payload = stage.plan().toString();
        String visualStyleCard = stage.plan().path("visual_direction").path("selected").asString("").strip();
        ObjectNode metadata = JSON.createObjectNode()
            .put("schema", ArticlePlan.SCHEMA)
            .put("promptVersion", ArticleAutoContent.planPromptVersion())
            .put("model", ArticleAutoContent.MODEL)
            .put("formatProfile", format.id())
            .put("formatProfileVersion", format.version())
            .put("formatProfileHash", format.contentHash());
        if (topicStrategy != null) {
            metadata.put("topic", topicStrategy.id());
        }
        if (profile != null) {
            metadata.put("accountProfileVersion", profile.version()).put("accountProfileHash", profile.contentHash());
        }
        if (!visualStyleCard.isEmpty()) {
            metadata.put("visualStyleCard", visualStyleCard);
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
        log.info("图文策划完成 projectId={} taskId={} planArtifactId={} profile={} format={} visualDirection={}",
            projectId, run.taskId(), artifact.getId(), profile == null ? "none" : profile.version(), format.id(),
            visualStyleCard.isEmpty() ? "none" : visualStyleCard);
        return result(json);
    }

    /** 近期已用视觉方向摘要：只作策划防重复参考，不是闸；读取失败按无摘要继续并记 WARN。 */
    private Map<String, Integer> recentVisualDirections() {
        try {
            Map<String, Integer> counts = artifacts.recentPlanStyleCards(20);
            return counts == null ? Map.of() : counts;
        } catch (RuntimeException e) {
            log.warn("图文近期视觉方向摘要读取失败，策划按无摘要继续 reason={}", e.toString());
            return Map.of();
        }
    }

    private void verifyReworkArtifact(long projectId, JsonNode frozen, String field, String kind) {
        long id = frozen.path(field + "ArtifactId").asLong(0);
        var artifact = artifacts.get(id);
        // 来源和语料的业务哈希是提取后的文本摘要，文件完整性始终核对存储层字节摘要。
        if (!Long.valueOf(projectId).equals(artifact.getProjectId()) || !kind.equals(artifact.getKind())
            || !DigestUtil.sha256Hex(artifacts.read(id)).equals(artifact.getSha256())
            || (!"source".equals(field) && !"corpus".equals(field)
            && !artifact.getSha256().equals(frozen.path(field + "Sha256").asString("")))) {
            throw new HeronBusinessException(409, "article_rework_mismatch", "原稿产物归属或指纹不匹配：" + kind);
        }
    }

    /** 初稿：按冻结计划写结构化正文，执行结构闸和定向修复；不做事实审核和选图。 */
    ProductionResultVo draft(ProductionRunVo run, JsonNode input) {
        long projectId = run.bizId();
        long actor = input.path("ownerId").asLong(0);
        long planArtifactId = input.path("planArtifactId").asLong(0);
        long sourceArtifactId = input.path("sourceArtifactId").asLong(0);
        String account = input.path("accountId").asString("");

        String inputHash = cacheInputHash(run, input);
        String configHash = configHash(NODE_DRAFT, ArticleAutoContent.draftPromptVersion(),
            ArticleAutoContent.MODEL, ArticleAutoContent.MODEL_PARAMS_VERSION,
            String.valueOf(content.repairRounds()), claimPolicyFingerprint(),
            input.path("accountProfileHash").asString(""), input.path("formatProfileHash").asString(""));
        Optional<ArticleStageCacheService.Hit> cached = stageCache.find(projectId, NODE_DRAFT, inputHash, configHash);
        if (cached.isPresent()) {
            return result(cached.get().outputJson());
        }
        JsonNode resumedDraft = resumedOutput(input, "draft.compose");
        if (resumedDraft != null) {
            verifyDraftResume(projectId, resumedDraft, input);
            if (input.path("resume").path("reviseDraft").asBoolean(false)) {
                JsonNode plan = readArtifactJson(planArtifactId, "策划");
                AccountProfileSnapshot profile = frozenProfile(account, input, plan);
                ArticleFormatProfile format = format(input);
                NewsArticleBody body = evidenceBody(input, sourceArtifactId);
                String source = corpusText(input, body);
                ArticleAutoContent.PlanStage planned = new ArticleAutoContent.PlanStage(plan, profile, account,
                    source, content.sourceForModel(source), format);
                JsonNode originalDraft = readArtifactJson(resumedDraft.path("draftArtifactId").asLong(0), "初稿");
                JsonNode revised = content.reviseDraftStage(input.path("title").asString(""), body, planned, originalDraft);
                String payload = revised.toString();
                HeronArticleArtifact artifact = artifacts.storeText(projectId, null, run.taskId(), null, "DRAFT", payload,
                    JSON.createObjectNode().put("promptVersion", ArticleAutoContent.draftPromptVersion())
                        .put("model", ArticleAutoContent.MODEL).put("stage", "revised")
                        .put("sourceDraftSha256", resumedDraft.path("draftSha256").asString("")).toString(), actor);
                ObjectNode out = base(input);
                out.put("planArtifactId", planArtifactId).put("planSha256", input.path("planSha256").asString(""))
                    .put("draftArtifactId", artifact.getId()).put("draftSha256", sha(payload))
                    .put("draftPromptVersion", ArticleAutoContent.draftPromptVersion())
                    .put("accountProfileVersion", profile == null ? "" : value(profile.version()))
                    .put("accountProfileHash", profile == null ? "" : value(profile.contentHash()));
                carryResume(input, out);
                stageCache.put(projectId, NODE_DRAFT, inputHash, configHash, artifact.getId(), out.toString(), actor);
                log.info("图文最小修订稿完成 projectId={} taskId={} draftArtifactId={} sourceDraftSha={} revisedDraftSha={}",
                    projectId, run.taskId(), artifact.getId(),
                    shortened(resumedDraft.path("draftSha256").asString("")), shortened(sha(payload)));
                return result(out.toString());
            }
            ObjectNode out = (ObjectNode) resumedDraft.deepCopy();
            carryResume(input, out);
            log.info("图文初稿复用冻结产物 projectId={} taskId={} draftArtifactId={} draftSha={}",
                projectId, run.taskId(), resumedDraft.path("draftArtifactId").asLong(0),
                shortened(resumedDraft.path("draftSha256").asString("")));
            return result(out.toString());
        }

        JsonNode plan = readArtifactJson(planArtifactId, "策划");
        AccountProfileSnapshot profile = frozenProfile(account, input, plan);
        ArticleFormatProfile format = format(input);
        NewsArticleBody body = evidenceBody(input, sourceArtifactId);
        String source = corpusText(input, body);
        ArticleAutoContent.PlanStage planned = new ArticleAutoContent.PlanStage(plan, profile, account,
            source, content.sourceForModel(source), format);

        boolean revised = input.has("revisedParagraphs");
        JsonNode draft;
        if (revised) {
            draft = readArtifactJson(input.path("draftArtifactId").asLong(0), "原稿");
            applyParagraphEdits(draft, input.path("revisedParagraphs"));
            ArticleDrafter.registerExactQuotes(draft, plan, source);
            ArticleDrafter.rejectDraftShape(draft, plan, source, format);
        } else {
            draft = content.draftStage(input.path("title").asString(""), body, planned);
        }
        String payload = draft.toString();
        String author = revised ? "user:" + input.path("reworkActorId").asLong() : ArticleAutoContent.MODEL;
        HeronArticleArtifact artifact = artifacts.storeText(projectId, null, run.taskId(), null, "DRAFT",
            payload, JSON.createObjectNode().put("promptVersion", ArticleAutoContent.draftPromptVersion())
                .put("model", author).toString(), actor);

        ObjectNode out = base(input);
        out.put("draftArtifactId", artifact.getId());
        out.put("draftSha256", sha(payload));
        out.put("planArtifactId", planArtifactId);
        out.put("planSha256", value(input.path("planSha256").asString("")));
        out.put("draftPromptVersion", ArticleAutoContent.draftPromptVersion());
        if (revised) {
            out.set("visualArtifactId", input.path("visualArtifactId"));
            out.set("visualSha256", input.path("visualSha256"));
            out.set("offerCount", input.path("offerCount"));
        }
        out.put("accountProfileVersion", profile == null ? "" : value(profile.version()));
        out.put("accountProfileHash", profile == null ? "" : value(profile.contentHash()));
        String json = out.toString();
        stageCache.put(projectId, NODE_DRAFT, inputHash, configHash, artifact.getId(), json, actor);
        log.info("图文初稿完成 projectId={} taskId={} draftArtifactId={}",
            projectId, run.taskId(), artifact.getId());
        return result(json);
    }

    static void applyParagraphEdits(JsonNode draft, JsonNode edits) {
        JsonNode paragraphs = draft.path("paragraphs");
        if (!paragraphs.isArray() || !edits.isArray() || paragraphs.size() != edits.size() || edits.isEmpty()) {
            throw new HeronBusinessException(409, "article_rework_alignment", "初稿和成稿段落无法一一对应，请重新生产");
        }
        for (int i = 0; i < edits.size(); i++) {
            if (!(paragraphs.get(i) instanceof ObjectNode paragraph) || !edits.get(i).isString()) {
                throw new HeronBusinessException(409, "article_rework_invalid", "修订只接受段落正文");
            }
            paragraph.put("text", edits.get(i).asString());
        }
    }

    /** 视觉候选：按初稿 image_query 搜图并冻结候选清单；最终选图仍由审核阶段完成。 */
    ProductionResultVo visual(ProductionRunVo run, JsonNode input) {
        if (input.has("previousVersionId")) return result(input.toString());
        long projectId = run.bizId();
        JsonNode resumedVisual = resumedOutput(input, "visual.acquire");
        if (resumedVisual != null) {
            verifyVisualResume(projectId, resumedVisual, input);
            if (resumedVisual.path("draftSha256").asString("").equals(input.path("draftSha256").asString(""))) {
                ObjectNode out = (ObjectNode) resumedVisual.deepCopy();
                out.put("planArtifactId", input.path("planArtifactId").asLong(0))
                    .put("planSha256", input.path("planSha256").asString(""))
                    .put("draftArtifactId", input.path("draftArtifactId").asLong(0))
                    .put("draftSha256", input.path("draftSha256").asString(""))
                    .put("visualArtifactId", resumedVisual.path("visualArtifactId").asLong(0))
                    .put("visualSha256", resumedVisual.path("visualSha256").asString(""))
                    .put("offerCount", resumedVisual.path("offerCount").asInt(0));
                carryResume(input, out);
                log.info("图文视觉候选复用冻结产物 projectId={} taskId={} visualArtifactId={} draftSha={}",
                    projectId, run.taskId(), resumedVisual.path("visualArtifactId").asLong(0),
                    shortened(input.path("draftSha256").asString("")));
                return result(out.toString());
            }
            // 最小修订稿改变了段号或卡片布局：按新稿与冻结策划重建候选（程序化图确定性生成，不调创作模型）。
            log.info("图文视觉候选随修订稿重建 projectId={} taskId={} frozenDraftSha={} currentDraftSha={}",
                projectId, run.taskId(), shortened(resumedVisual.path("draftSha256").asString("")),
                shortened(input.path("draftSha256").asString("")));
        }
        long actor = input.path("ownerId").asLong(0);
        long draftArtifactId = input.path("draftArtifactId").asLong(0);
        String provider = input.path("provider").asString("");
        String knowledgeProvider = input.path("knowledgeProvider").asString("");
        boolean knowledgeDefault = SourceType.KNOWLEDGE_PACK.equals(
            SourceType.normalize(input.path("sourceType").asString(SourceType.NEWS)));
        String inputHash = cacheInputHash(run, input);
        String configHash = configHash(NODE_VISUAL, ArticleImageSources.VERSION, IllustrationSource.VERSION, VisualImageSource.VERSION, "visual-acquire",
            provider, knowledgeProvider, String.valueOf(knowledgeDefault));
        Optional<ArticleStageCacheService.Hit> cached = stageCache.find(projectId, NODE_VISUAL, inputHash, configHash);
        if (cached.isPresent()) {
            return result(cached.get().outputJson());
        }

        JsonNode draft = readArtifactJson(draftArtifactId, "初稿");
        Map<Integer, List<ArticleImageSources.Candidate>> offers = content.visualStage(draft, provider,
            knowledgeProvider, knowledgeDefault);
        String payload = offersJson(offers);
        HeronArticleArtifact artifact = artifacts.storeText(projectId, null, run.taskId(), null, "VISUAL",
            payload, JSON.createObjectNode().put("provider", provider).put("knowledgeProvider", knowledgeProvider)
                .put("knowledgeDefault", knowledgeDefault).put("offerCount", offers.size()).toString(), actor);

        ObjectNode out = base(input);
        out.put("visualArtifactId", artifact.getId());
        out.put("visualSha256", sha(payload));
        out.put("offerCount", offers.size());
        out.put("draftArtifactId", draftArtifactId);
        out.put("draftSha256", value(input.path("draftSha256").asString("")));
        // 质量审核只依赖 visual.acquire，必须把策划谱系继续传下去，否则审核阶段无法定位 PLAN/DRAFT。
        out.put("planArtifactId", input.path("planArtifactId").asLong(0));
        out.put("planSha256", value(input.path("planSha256").asString("")));
        carryResume(input, out);
        String json = out.toString();
        // 修订稿重建的视觉候选只属于本任务，仍写入阶段缓存供同任务重试复用。
        if (resumedOutput(input, "visual.acquire") == null) {
            stageCache.put(projectId, NODE_VISUAL, inputHash, configHash, artifact.getId(), json, actor);
        }
        log.info("图文视觉候选完成 projectId={} taskId={} visualArtifactId={} offers={}",
            projectId, run.taskId(), artifact.getId(), offers.size());
        return result(json);
    }

    /**
     * 质量审核：独立事实审核 + 编辑质量评分 + Claim 编译 + 全量 Claim 语义复核。
     *
     * <p>同一初稿复用 visual.acquire 的候选；定向修复改动 image_query 时才重新搜图。
     */
    ProductionResultVo audit(ProductionRunVo run, JsonNode input) {
        long projectId = run.bizId();
        long actor = input.path("ownerId").asLong(0);
        String inputHash = cacheInputHash(run, input);
        ArticleFormatProfile format = format(input);
        String configHash = configHash(NODE_AUDIT, ArticleQualityReviewService.SCHEMA, ArticleAutoContent.auditPromptVersion(),
            ArticleAutoContent.MODEL, ArticleAutoContent.MODEL_PARAMS_VERSION,
            String.valueOf(content.repairRounds()),
            ArticleQualityGate.fingerprint(format.limits(), format.gate()),
            ArticleClaimCompiler.VERSION, value(qualityPolicy.getReviewerModel()),
            value(qualityPolicy.getSemanticPromptVersion()), String.valueOf(qualityPolicy.getSemanticBatchSize()),
            String.valueOf(qualityPolicy.getSemanticBatchAttempts()),
            String.valueOf(qualityPolicy.getMaxSemanticClaims()), value(qualityPolicy.getPublishGateMode()),
            claimPolicyFingerprint(), input.path("accountProfileHash").asString(""),
            input.path("formatProfileHash").asString(""));
        Optional<ArticleStageCacheService.Hit> cached = stageCache.find(projectId, NODE_AUDIT, inputHash, configHash);
        if (cached.isPresent()) {
            return result(cached.get().outputJson());
        }

        // 审核检查点恢复：同一输入与配置下已落盘的最佳候选（SHA 校验通过）优先于原始初稿，
        // 重试不再从 visual.acquire 的旧快照重做；候选所属项目/类型/摘要任一不符立即拒绝。
        ObjectNode effectiveInput = (ObjectNode) input.deepCopy();
        ObjectNode resumedFrom = null;
        int priorCandidateScore = -1;
        Optional<ArticleStageCacheService.Hit> candidateHit = stageCache.find(projectId, AUDIT_CANDIDATE, inputHash, configHash);
        if (candidateHit.isPresent()) {
            JsonNode state = readObject(candidateHit.get().outputJson(), "审核候选检查点不可读");
            long candidateDraftId = state.path("draftArtifactId").asLong(0);
            long candidateVisualId = state.path("visualArtifactId").asLong(0);
            String candidateDraftSha = state.path("draftSha256").asString("");
            String candidateVisualSha = state.path("visualSha256").asString("");
            verifyArtifact(projectId, candidateDraftId, "AUDIT_CANDIDATE", candidateDraftSha);
            verifyArtifact(projectId, candidateVisualId, "AUDIT_VISUAL", candidateVisualSha);
            effectiveInput.put("draftArtifactId", candidateDraftId).put("draftSha256", candidateDraftSha)
                .put("visualArtifactId", candidateVisualId).put("visualSha256", candidateVisualSha)
                .put("offerCount", state.path("offerCount").asInt(0));
            priorCandidateScore = state.path("combined").asInt(-1);
            resumedFrom = JSON.createObjectNode();
            resumedFrom.put("round", state.path("round").asInt(0)).put("combined", priorCandidateScore)
                .put("draftArtifactId", candidateDraftId).put("draftSha256", candidateDraftSha)
                .put("visualArtifactId", candidateVisualId).put("visualSha256", candidateVisualSha)
                .put("originalDraftSha256", state.path("originalDraftSha256").asString(""));
            log.info("图文审核从最佳候选恢复 projectId={} taskId={} round={} combined={} draftSha={}",
                projectId, run.taskId(), state.path("round").asInt(0), priorCandidateScore,
                shortened(candidateDraftSha));
        }

        // 独立复核失败时保留可重放的同 Run 内容检查点，但它不是完整审核结果。
        var checkpoint = stageCache.find(projectId, AUDIT_CHECKPOINT, inputHash, configHash);
        ObjectNode out;
        ArticleClaimCompiler.Compiled compiled;
        if (checkpoint.isPresent()) {
            out = (ObjectNode) readObject(checkpoint.get().outputJson(), "内容质审检查点不可读");
            JsonNode document = readArtifactJson(out.path("documentArtifactId").asLong(), "成稿");
            JsonNode snapshot = readArtifactJson(out.path("snapshotArtifactId").asLong(), "证据快照");
            JsonNode audit = readArtifactJson(out.path("auditArtifactId").asLong(), "Claim 审计");
            if (!sha(document.toString()).equals(out.path("contentSha256").asString(""))
                || !sha(snapshot.toString()).equals(out.path("snapshotSha256").asString(""))
                || !sha(audit.toString()).equals(out.path("auditSha256").asString(""))) {
                throw new HeronBusinessException(409, "article_audit_checkpoint_hash", "内容质审检查点：成稿、证据或 Claim 审计指纹不一致");
            }
            compiled = ArticleClaimCompiler.Compiled.restore(ArticleDocument.fromLegacy(document), snapshot, audit.path("claims"), audit);
        } else {
            var checked = auditContent(run, effectiveInput, inputHash, configHash, priorCandidateScore,
                input.path("draftSha256").asString(""));
            out = checked.output();
            compiled = checked.compiled();
            stageCache.put(projectId, AUDIT_CHECKPOINT, inputHash, configHash,
                out.path("documentArtifactId").asLong(), out.toString(), actor);
        }
        if (resumedFrom != null) out.set("resumedFrom", resumedFrom);

        JsonNode priorSemantic = priorSemantic(input);
        ArticleQualityReviewService.Result semantic = priorSemantic == null
            ? qualityReview.review(run, compiled.document(), compiled.ledger(), compiled.snapshot())
            : qualityReview.review(run, compiled.document(), compiled.ledger(), compiled.snapshot(), priorSemantic);
        String semanticJson = semantic.json().toString();
        HeronArticleArtifact semanticArtifact = artifacts.storeText(projectId, null, run.taskId(), null, "SEMANTIC",
            semanticJson, "{\"schema\":\"" + ArticleQualityReviewService.SCHEMA + "\"}", actor);
        if (semantic.failedBatches() > 0) {
            log.warn("图文独立复核批次失败 projectId={} taskId={} semanticArtifactId={} failedBatches={}",
                projectId, run.taskId(), semanticArtifact.getId(), semantic.failedBatches());
            throw new HeronBusinessException(503, "article_semantic_retry_required", "独立语义复核闸："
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
        JsonNode qualityReportJson = readArtifactJson(out.path("qualityArtifactId").asLong(), "质量报告");
        ArticleGateVerdict verdict = ArticleGateVerdict.evaluate(qualityReportJson, compiled.pass(),
            semantic.available(), semantic.complete(), semantic.contradicted(), semantic.insufficient(),
            semantic.editorialPass());
        out.set("verdict", verdict.toJson());
        out.put("qualityVerdict", verdict.state().name());
        log.info("图文审核终态 projectId={} taskId={} verdict={} reason={}",
            projectId, run.taskId(), verdict.state(), verdict.reason());
        String json = out.toString();
        if (semantic.available() && semantic.complete()) {
            stageCache.put(projectId, NODE_AUDIT, inputHash, configHash, out.path("documentArtifactId").asLong(), json, actor);
        }
        log.info("图文审核完成 projectId={} taskId={} gatePass={} semantic={}/{} complete={} batches={} failed={}",
            projectId, run.taskId(), compiled.pass(), semantic.reviewedClaims(), semantic.expectedClaims(),
            semantic.complete(), semantic.batchCount(), semantic.failedBatches());
        return result(json);
    }

    record AuditContent(ObjectNode output, ArticleClaimCompiler.Compiled compiled) { }

    /**
     * 同篇修订的上一版独立复核产物：只用于按稳定哈希复用未改动主张的既有结论；
     * 读不到或格式不符时返回 null，退回全量复核，不阻断审核。
     */
    private JsonNode priorSemantic(JsonNode input) {
        long previousVersionId = input.path("previousVersionId").asLong(0);
        if (previousVersionId <= 0) return null;
        try {
            HeronArticleArtifact prior = artifacts.latest(previousVersionId, "SEMANTIC");
            if (prior == null) return null;
            return JSON.readTree(new String(artifacts.read(prior.getId()), StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            log.warn("图文增量复核读取上版 SEMANTIC 失败，按全量复核继续 versionId={} reason={}",
                previousVersionId, e.toString());
            return null;
        }
    }

    /** 完成作者侧审核和编译，留下与独立复核结果分离的内容检查点。 */
    AuditContent auditContent(ProductionRunVo run, JsonNode input, String inputHash, String configHash,
                              int priorCandidateScore, String lineageDraftSha) {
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
        NewsArticleBody body = evidenceBody(input, sourceArtifactId);
        ArticleSourceCorpus corpus = frozenCorpus(input);
        String source = corpus == null
            ? content.source(body, ArticleResearchBodyFetcher.bodySelector(body.html(), input.path("selector").asString("")))
            : corpus.text();
        List<String> frozenSources = corpus == null ? List.of(source) : corpus.sourceTexts();
        ArticleAutoContent.PlanStage planned = new ArticleAutoContent.PlanStage(plan, profile, account,
            source, content.sourceForModel(source), format);

        // 局部修订只写段落 text，段号、检索词和图源均未改变；冻结候选无需重新搜索。
        boolean knowledgeDefault = SourceType.KNOWLEDGE_PACK.equals(
            SourceType.normalize(input.path("sourceType").asString(SourceType.NEWS)));
        ObjectNode trace = JSON.createObjectNode();
        trace.put("schema", "heron-article-audit/1");
        trace.put("taskId", run.taskId()).put("attemptNo", run.attemptNo());
        trace.put("inputDraftSha256", draftSha).put("lineageDraftSha256", value(lineageDraftSha));
        trace.put("planArtifactId", planArtifactId).put("draftArtifactId", draftArtifactId)
            .put("visualArtifactId", visualArtifactId);
        ArrayNode rounds = trace.putArray("rounds");
        int[] bestScore = { priorCandidateScore };
        ArticleAutoContent.AuditHooks hooks = auditHooks(run, input, plan, body, projectId, actor, inputHash,
            configHash, trace, rounds, bestScore, value(lineageDraftSha));
        ArticleAutoContent.Result audited;
        try {
            audited = content.auditStage(input.path("title").asString(""), body,
                planned, draft, offers, input.path("provider").asString(""),
                input.path("knowledgeProvider").asString(""), knowledgeDefault, frozenSources, hooks);
        } catch (HeronBusinessException e) {
            trace.put("state", "failed").put("errorCode", e.getCode() == null ? "" : e.getCode())
                .put("errorReason", clipped(e.getMessage(), 1000)).put("roundsUsed", rounds.size());
            HeronArticleArtifact auditTrace = artifacts.storeText(projectId, null, run.taskId(), null, "AUDIT_TRACE",
                trace.toString(), "{\"schema\":\"heron-article-audit/1\",\"state\":\"failed\"}", actor);
            log.info("图文审核未通过，保留审核轨迹 projectId={} taskId={} auditTraceArtifactId={} code={}",
                projectId, run.taskId(), auditTrace.getId(), e.getCode());
            if (e instanceof ArticleFactRepairLoop.Terminal terminal) {
                // 节点失败时 output_snapshot 不落库：每轮版本、计划、模型输出和校验结果单独存成产物，失败原因里给出产物号。
                HeronArticleArtifact repairTrace = artifacts.storeText(projectId, null, run.taskId(), null, "REPAIR_TRACE",
                    terminal.trace().toString(), "{\"schema\":\"" + ArticleFactRepairLoop.TRACE_SCHEMA + "\"}", actor);
                log.info("图文 事实修复终止 projectId={} taskId={} state={} repairTraceArtifactId={}",
                    projectId, run.taskId(), terminal.trace().path("state").asString(""), repairTrace.getId());
                // 产物号放在最前：失败原因落库会截断到 2000 字。
                throw new HeronBusinessException(409, terminal.getCode(),
                    "修复记录 " + repairTrace.getId() + "；" + terminal.getMessage());
            }
            throw e;
        }
        if (audited.claim() == null) {
            throw new HeronBusinessException(409, "article_compile_missing", "生成结果缺少 Claim 编译账本");
        }
        boolean provisional = audited.qualityReport().path("candidate_only").asBoolean(false);
        trace.put("state", "succeeded").put("provisional", provisional)
            .put("qualityPass", audited.qualityReport().path("scores").path("pass").asBoolean(false))
            .put("combined", audited.qualityReport().path("scores").path("combined").asInt(0))
            .put("roundsUsed", rounds.size());
        HeronArticleArtifact auditTraceArtifact = artifacts.storeText(projectId, null, run.taskId(), null, "AUDIT_TRACE",
            trace.toString(), "{\"schema\":\"heron-article-audit/1\",\"state\":\"succeeded\"}", actor);
        log.info("图文审核轨迹已落盘 projectId={} taskId={} auditTraceArtifactId={} rounds={} provisional={}",
            projectId, run.taskId(), auditTraceArtifact.getId(), rounds.size(), provisional);
        String documentJson = audited.article().toString();
        String qualityJson = audited.qualityReport().toString();
        String snapshotJson = audited.claim().snapshotJson().toString();
        String auditJson = audited.claim().auditJson().toString();
        HeronArticleArtifact documentArtifact = artifacts.storeText(projectId, null, run.taskId(), null, "DOCUMENT",
            documentJson, "{\"schema\":\"" + ArticleDocument.SCHEMA + "\"}", actor);
        HeronArticleArtifact qualityArtifact = artifacts.storeText(projectId, null, run.taskId(), null, "QUALITY",
            qualityJson, "{\"schema\":\"heron-article-quality/1\"}", actor);
        HeronArticleArtifact snapshotArtifact = artifacts.storeText(projectId, null, run.taskId(), null, "EVIDENCE_SNAPSHOT",
            snapshotJson, "{\"segmenterVersion\":\"article-line\"}", actor);
        HeronArticleArtifact auditArtifact = artifacts.storeText(projectId, null, run.taskId(), null, "REVIEW",
            auditJson, "{\"schema\":\"article-claim-audit\"}", actor);

        ObjectNode out = base(input);
        out.put("planArtifactId", planArtifactId);
        out.put("planSha256", input.path("planSha256").asString(""));
        out.put("draftArtifactId", draftArtifactId);
        out.put("draftSha256", draftSha);
        out.put("visualArtifactId", visualArtifactId);
        out.put("visualSha256", input.path("visualSha256").asString(""));
        out.put("documentArtifactId", documentArtifact.getId());
        out.put("auditTraceArtifactId", auditTraceArtifact.getId());
        out.put("auditTraceSha256", auditTraceArtifact.getSha256());
        out.put("candidateOnly", provisional);
        // 审核中可能删并段落或重选图。修订要按最终卡位恢复，不能盲套初稿的段号。
        ObjectNode revision = base(input);
        revision.put("planArtifactId", planArtifactId).put("planSha256", input.path("planSha256").asString(""));
        var finalDraft = artifacts.storeText(projectId, null, run.taskId(), null, "DRAFT",
            audited.reviewedDraft().toString(), "{\"stage\":\"reviewed\"}", actor);
        var finalOffers = artifacts.storeText(projectId, null, run.taskId(), null, "VISUAL",
            offersJson(audited.reviewedOffers()), "{\"stage\":\"reviewed\"}", actor);
        revision.put("draftArtifactId", finalDraft.getId()).put("draftSha256", finalDraft.getSha256());
        revision.put("visualArtifactId", finalOffers.getId()).put("visualSha256", finalOffers.getSha256());
        revision.put("offerCount", audited.reviewedOffers().size());
        out.set("reworkBase", revision);
        out.put("qualityArtifactId", qualityArtifact.getId());
        out.put("snapshotArtifactId", snapshotArtifact.getId());
        out.put("auditArtifactId", auditArtifact.getId());
        out.put("documentSha256", sha(documentJson));
        out.put("contentSha256", sha(documentJson));
        out.put("qualitySha256", sha(qualityJson));
        out.put("snapshotSha256", sha(snapshotJson));
        out.put("auditSha256", sha(auditJson));
        out.put("gatePass", audited.claim().pass());
        out.put("authorIdentity", audited.authorIdentity());
        if (input.has("reworkActorId")) out.put("authorIdentity", "user:" + input.path("reworkActorId").asLong());
        out.put("reviewQuote", audited.reviewQuote());
        out.put("accountProfileVersion", profile == null ? "" : value(profile.version()));
        out.put("accountProfileHash", profile == null ? "" : value(profile.contentHash()));
        ObjectNode picks = out.putObject("picks");
        audited.picks().forEach((slot, pick) -> pick.writeTo(picks.putObject(slot)));
        return new AuditContent(out, audited.claim());
    }

    /** 从恢复输入的 {@code resume.<nodeKey>} 读取冻结节点输出；没有该节点时返回 null，损坏直接拒绝。 */
    private JsonNode resumedOutput(JsonNode input, String nodeKey) {
        JsonNode resume = input.path("resume");
        if (!resume.isObject()) return null;
        JsonNode frozen = resume.path(nodeKey);
        if (frozen.isMissingNode() || frozen.isNull()) return null;
        String raw = frozen.isTextual() ? frozen.asString() : frozen.toString();
        if (raw == null || raw.isBlank()) return null;
        try {
            JsonNode parsed = JSON.readTree(raw);
            if (!parsed.isObject()) throw new IllegalArgumentException("not object");
            return parsed;
        } catch (RuntimeException e) {
            throw new HeronBusinessException(409, "article_resume_invalid", "恢复输入中的冻结节点不是合法 JSON：" + nodeKey);
        }
    }

    /** 把恢复标记继续传给下游，后续节点才能识别同一份冻结产物（不进入业务事实）。 */
    private static void carryResume(JsonNode input, ObjectNode out) {
        if (input.has("resume")) out.set("resume", input.path("resume"));
    }

    private void verifyResearchResume(long projectId, JsonNode out) {
        String sourceType = SourceType.normalize(out.path("sourceType").asString(SourceType.NEWS));
        String sourceKind = SourceType.isNews(sourceType) ? "RAW_SOURCE" : "RESEARCH_PACKAGE";
        verifyArtifact(projectId, out.path("sourceArtifactId").asLong(0), sourceKind, "");
        verifyArtifact(projectId, out.path("corpusArtifactId").asLong(0), "RESEARCH_CORPUS", "");
        verifyArtifact(projectId, out.path("researchBriefArtifactId").asLong(0), "RESEARCH_BRIEF",
            out.path("researchBriefSha256").asString(""));
    }

    private void verifyPlanResume(long projectId, JsonNode out) {
        verifyResearchResume(projectId, out);
        verifyArtifact(projectId, out.path("planArtifactId").asLong(0), "PLAN", out.path("planSha256").asString(""));
    }

    private void verifyDraftResume(long projectId, JsonNode out, JsonNode input) {
        long planId = out.path("planArtifactId").asLong(0);
        String planSha = out.path("planSha256").asString("");
        verifyArtifact(projectId, planId, "PLAN", planSha);
        if ((input.path("planArtifactId").asLong(0) > 0 && planId != input.path("planArtifactId").asLong(0))
            || !planSha.equals(input.path("planSha256").asString(""))) {
            throw new HeronBusinessException(409, "article_resume_mismatch", "冻结初稿与上游策划谱系不一致");
        }
        verifyArtifact(projectId, out.path("draftArtifactId").asLong(0), "DRAFT", out.path("draftSha256").asString(""));
    }

    private void verifyVisualResume(long projectId, JsonNode out, JsonNode input) {
        long planId = out.path("planArtifactId").asLong(0);
        String planSha = out.path("planSha256").asString("");
        if ((planId > 0 && planId != input.path("planArtifactId").asLong(0))
            || (input.has("planSha256") && !planSha.isBlank() && !planSha.equals(input.path("planSha256").asString("")))) {
            throw new HeronBusinessException(409, "article_resume_mismatch", "冻结视觉候选与上游策划谱系不一致");
        }
        verifyArtifact(projectId, out.path("draftArtifactId").asLong(0), "DRAFT", out.path("draftSha256").asString(""));
        verifyArtifact(projectId, out.path("visualArtifactId").asLong(0), "VISUAL", out.path("visualSha256").asString(""));
    }

    /** 审核检查点挂钩实现：原始 JSON 落内容寻址产物，轨迹只留摘要引用；候选/审稿结论按 SHA 键复用。 */
    private ArticleAutoContent.AuditHooks auditHooks(ProductionRunVo run, JsonNode input, JsonNode plan, NewsArticleBody body,
                                                     long projectId, long actor, String inputHash, String configHash,
                                                     ObjectNode trace, ArrayNode rounds, int[] bestScore,
                                                     String lineageDraftSha) {
        String title = input.path("title").asString("");
        return new ArticleAutoContent.AuditHooks() {
            @Override
            public JsonNode cachedReview(String reviewKey) {
                Optional<ArticleStageCacheService.Hit> hit = stageCache.find(projectId, AUDIT_REVIEW_CACHE, reviewKey, configHash);
                if (hit.isEmpty()) return null;
                try {
                    return JSON.readTree(hit.get().outputJson());
                } catch (RuntimeException e) {
                    log.warn("图文审稿缓存不可解析，按重新审稿继续 key={} reason={}", shortened(reviewKey), e.getClass().getSimpleName());
                    return null;
                }
            }

            @Override
            public void rememberReview(String reviewKey, JsonNode review) {
                try {
                    String payload = review.toString();
                    HeronArticleArtifact artifact = artifacts.storeText(projectId, null, run.taskId(), null, "AUDIT_REVIEW", payload,
                        JSON.createObjectNode().put("schema", "heron-article-review/1").put("promptConfig", shortened(configHash)).toString(), actor);
                    stageCache.put(projectId, AUDIT_REVIEW_CACHE, reviewKey, configHash, artifact.getId(), payload, actor);
                } catch (RuntimeException e) {
                    // 审稿原文落盘失败不能吞掉已成功的审核结论，但必须留 warn 定位缺失的审稿缓存。
                    log.warn("图文审稿缓存写入失败 projectId={} taskId={} key={} reason={}",
                        projectId, run.taskId(), shortened(reviewKey), e.toString());
                }
            }

            @Override
            public void checkpoint(ArticleAutoContent.AuditCheckpoint cp) {
                try {
                    ObjectNode row = rounds.addObject();
                    row.put("round", cp.round()).put("action", cp.action())
                        .put("failureCode", cp.failureCode() == null ? "" : cp.failureCode());
                    String draftSha = sha(cp.draft().toString());
                    row.put("draftSha256", draftSha).put("eligible", cp.eligible());
                    if (cp.review() != null) {
                        HeronArticleArtifact reviewArtifact = artifacts.storeText(projectId, null, run.taskId(), null,
                            "AUDIT_REVIEW", cp.review().toString(), "{\"schema\":\"heron-article-review/1\"}", actor);
                        row.put("reviewArtifactId", reviewArtifact.getId()).put("reviewSha256", reviewArtifact.getSha256())
                            .put("reviewPass", cp.review().path("pass").asBoolean(false));
                        row.put("factFindingCount", cp.review().path("fact_findings").size());
                        row.put("reviewReason", clipped(cp.review().path("reason").asString(""), 200));
                        JsonNode quality = cp.review().path("quality");
                        if (quality.isObject()) {
                            ObjectNode summary = row.putObject("reviewQuality");
                            for (String dim : List.of("hook", "clarity", "specificity", "insight", "information_gain",
                                "emotional_pull", "readability", "platform_fit", "ai_smell", "weakest_paragraph")) {
                                if (quality.has(dim)) summary.set(dim, quality.get(dim));
                            }
                            for (String list : List.of("must_fix", "polish")) {
                                if (quality.path(list).isArray()) summary.set(list, quality.path(list));
                            }
                            for (String text : List.of("one_line_upgrade", "comment")) {
                                if (quality.has(text)) summary.set(text, quality.get(text));
                            }
                        }
                    }
                    if (cp.report() != null) {
                        row.put("combined", cp.report().combinedScore())
                            .put("deterministic", cp.report().deterministicScore())
                            .put("editorial", cp.report().editorialScore())
                            .put("pass", cp.report().pass()).put("summary", cp.report().summary());
                        row.put("hardViolationCount", cp.report().hardViolations().size())
                            .put("mustFixCount", cp.report().mustFix().size())
                            .put("repairHintCount", cp.report().repairHints().size());
                    }
                    if (cp.compiled() != null) row.put("claimPass", cp.compiled().pass());
                    if (!cp.issues().isEmpty()) {
                        ArrayNode issueRows = row.putArray("issues");
                        cp.issues().stream().limit(8).forEach(item -> issueRows.add(clipped(item, 240)));
                    }
                    if (cp.result() != null && cp.report() != null && cp.review() != null && cp.compiled() != null) {
                        ObjectNode candidateQuality = ArticleAuditor.qualityReport(cp.result().article(), plan,
                            cp.review(), cp.report(), body, title, cp.compiled(), cp.visualAudit());
                        candidateQuality.put("candidate_round", cp.round());
                        HeronArticleArtifact qualityCandidate = artifacts.storeText(projectId, null, run.taskId(), null,
                            "QUALITY_CANDIDATE", candidateQuality.toString(),
                            "{\"schema\":\"heron-article-quality/1\",\"round\":" + cp.round() + "}", actor);
                        row.put("qualityCandidateArtifactId", qualityCandidate.getId())
                            .put("qualityCandidateSha256", qualityCandidate.getSha256());
                    }
                    if (cp.eligible() && cp.report() != null) {
                        int score = cp.report().combinedScore();
                        // 只在分数严格更高（或本轮就是终态候选）时覆盖最佳候选，保证持久化的是最高分候选。
                        if (score > bestScore[0]
                            || (score == bestScore[0] && "provisional_candidate".equals(cp.action()))) {
                            String draftJson = cp.draft().toString();
                            HeronArticleArtifact candidate = artifacts.storeText(projectId, null, run.taskId(), null,
                                "AUDIT_CANDIDATE", draftJson, JSON.createObjectNode().put("round", cp.round())
                                    .put("action", cp.action()).put("combined", score).toString(), actor);
                            String visualJson = offersJson(cp.offers());
                            HeronArticleArtifact candidateVisual = artifacts.storeText(projectId, null, run.taskId(), null,
                                "AUDIT_VISUAL", visualJson, JSON.createObjectNode().put("round", cp.round())
                                    .put("offerCount", cp.offers().size()).toString(), actor);
                            ObjectNode state = JSON.createObjectNode();
                            state.put("draftArtifactId", candidate.getId()).put("draftSha256", candidate.getSha256())
                                .put("visualArtifactId", candidateVisual.getId()).put("visualSha256", candidateVisual.getSha256())
                                .put("offerCount", cp.offers().size()).put("round", cp.round())
                                .put("combined", score).put("editorial", cp.report().editorialScore())
                                .put("originalDraftSha256", lineageDraftSha)
                                .put("taskId", run.taskId()).put("attemptNo", run.attemptNo());
                            stageCache.put(projectId, AUDIT_CANDIDATE, inputHash, configHash, candidate.getId(),
                                state.toString(), actor);
                            bestScore[0] = score;
                            row.put("candidateArtifactId", candidate.getId()).put("candidateSha256", candidate.getSha256())
                                .put("visualCandidateArtifactId", candidateVisual.getId());
                            log.info("图文审核候选检查点已落盘 projectId={} taskId={} round={} combined={} draftSha={}",
                                projectId, run.taskId(), cp.round(), score, shortened(candidate.getSha256()));
                        }
                    }
                } catch (RuntimeException e) {
                    // 检查点写入失败不能吞掉审核主流程，但必须留日志定位缺失的轨迹。
                    log.warn("图文审核检查点写入失败 projectId={} taskId={} round={} reason={}",
                        projectId, run.taskId(), cp.round(), e.toString());
                }
            }
        };
    }

    /** 生成：过渡图 article-legacy 的一次性生成阶段；新图不再使用。 */
    ProductionResultVo generate(ProductionRunVo run, JsonNode input) {
        long projectId = run.bizId();
        String sourceType = SourceType.normalize(input.path("sourceType").asString(SourceType.NEWS));
        if (!SourceType.isNews(sourceType)) {
            throw new HeronBusinessException(409, "article_source_unsupported:" + sourceType,
                "该来源类型的正文写作证据闸尚未落地: " + sourceType);
        }
        long sourceArtifactId = input.path("sourceArtifactId").asLong(0);
        if (sourceArtifactId <= 0) throw new HeronBusinessException(409, "article_research_missing", "缺少取证产物");
        long actor = input.path("ownerId").asLong(0);
        NewsArticleBody body = body(input, sourceArtifactId);
        ArticleAutoContent.Result draft = content.generate(input.path("title").asString(), body,
            ArticleResearchBodyFetcher.bodySelector(body.html(), input.path("selector").asString()),
            input.path("provider").asString(), input.path("knowledgeProvider").asString(), text(input, "accountId"));
        if (draft.claim() == null) {
            throw new HeronBusinessException(409, "article_compile_missing", "生成结果缺少 Claim 编译账本");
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
            "EVIDENCE_SNAPSHOT", draft.claim().snapshotJson().toString(),
            "{\"segmenterVersion\":\"article-line\"}", actor);
        HeronArticleArtifact auditArtifact = artifacts.storeText(projectId, null, run.taskId(), versionId,
            "REVIEW", draft.claim().auditJson().toString(), "{\"schema\":\"article-claim-audit\"}", actor);
        ArticleQualityReviewService.Result semantic = qualityReview.review(run, draft.claim().document(),
            draft.claim().ledger(), draft.claim().snapshot());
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
            .put("gatePass", draft.claim().pass());
        ArticleGateVerdict verdict = ArticleGateVerdict.evaluate(draft.qualityReport(), draft.claim().pass(),
            semantic.available(), semantic.complete(), semantic.contradicted(), semantic.insufficient(),
            semantic.editorialPass());
        out.set("verdict", verdict.toJson());
        out.put("qualityVerdict", verdict.state().name());
        ObjectNode picks = out.putObject("picks");
        draft.picks().forEach((slot, pick) -> pick.writeTo(picks.putObject(slot)));
        log.info("图文生成完成 projectId={} taskId={} versionId={} gatePass={}",
            projectId, run.taskId(), versionId, draft.claim().pass());
        return result(out);
    }
}

