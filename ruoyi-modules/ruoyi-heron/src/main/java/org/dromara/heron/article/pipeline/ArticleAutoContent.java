package org.dromara.heron.article.pipeline;

import org.dromara.heron.article.quality.ArticleQualityGate;
import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.intake.research.ArticleResearchBrief;
import org.dromara.heron.intake.research.ArticleResearchPackage;
import org.dromara.heron.intake.research.EvidenceItem;
import org.dromara.heron.intake.research.SourceType;
import org.dromara.heron.api.contract.ToutiaoArticleContract;
import org.dromara.heron.config.properties.ArticleClaimProperties;
import org.dromara.heron.article.workbench.ArticleVoiceService;
import org.dromara.heron.article.claim.ArticleClaim;
import org.dromara.heron.article.claim.ArticleClaimCompiler;
import org.dromara.heron.article.claim.ArticleClaimGate;
import org.dromara.heron.article.claim.NumericTokens;
import org.dromara.heron.intake.profile.AccountProfileService;
import org.dromara.heron.intake.source.ArticleResearchBodyFetcher;
import org.dromara.heron.domain.AccountProfileSnapshot;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.kernel.support.ModelJson;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.dromara.heron.kernel.artifact.ImageInspector;
import org.jsoup.Jsoup;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.BreakIterator;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 从已取证的公开正文生产头条可读稿。
 *
 * <p>链路：栏目画像 + 选题策划（骨架、边界、互动问题）→ 初稿 → 结构闸 → 事实/质量双审 →
 * 质量闸 → 定向修复（最多三轮）。事实闸只认原文引文；编辑闸把“能发”和“有人愿意看”分开度量。</p>
 */
@Slf4j
@Service
class ArticleAutoContent {
    static final String MODEL = "deepseek/deepseek-v4.1-flash";
    /** 模型请求参数版本；温度、top_p、最大 token 等默认值变化时递增。 */
    static final String MODEL_PARAMS_VERSION = "model-params/default";
    /** 局部修订轮次：每轮只改一处可定位的问题，真实复核常连续暴露新问题，给 5 轮留出收敛空间。 */
    static final int REPAIR_ROUNDS = 5;

    private static final Set<String> TOPICS = Set.of("technology", "life", "knowledge");
    private static final Set<String> TITLE_FORMULAS = Set.of(
        "数字清单", "反转结论", "对比站队", "疑问悬念", "情绪共鸣", "实用指南", "判断分析");
    private static final Set<String> SKELETONS = Set.of(
        "热点解读", "对比拆解", "清单指南", "痛点解法", "反差悬念", "机制解释", "冲突推进", "判断分析");
    private static final Set<String> HOOK_TYPES = Set.of("fact", "contrast", "question", "scene");
    private static final int MIN_PARAGRAPHS = 18;
    private static final int MAX_PARAGRAPHS = 30;
    private static final int MIN_IMAGE_PARAGRAPHS = 4;
    private static final int MAX_IMAGE_PARAGRAPHS = 8;
    private static final int LEAD_MAX = 120;
    private static final int MIN_PARAGRAPH = 20;
    private static final int MAX_PARAGRAPH = 200;
    private static final int MIN_BODY = 2200;
    private static final int MAX_BODY = 3000;
    private static final int OFFER_LIMIT = 8;
    /** 每段至少累积几张候选才停止兜底检索；单张候选一旦不可用整段就会失败。 */
    private static final int MIN_OFFERS = 3;
    /** 一次整篇重写至少要留的预算时间；低于它就别发请求，按预算耗尽收口。 */
    private static final Duration MIN_CALL_TIME = Duration.ofMinutes(2);
    /** 审稿 must_fix 里以“第 N 段”开头的条目可以改写成单段修订目标。 */
    private static final Pattern MUST_FIX_PARAGRAPH = Pattern.compile("^\\s*第\\s*(\\d{1,2})\\s*段");
    /** 中文双引号里的短语按引语核验，与 V2 Claim 抽取保持同一规则。 */
    private static final Pattern QUOTED = Pattern.compile("“([^”\\n]{4,120})”");
    /** V2 正文块编号是 p1..pN，直接映射到第 N 段。 */
    private static final Pattern BLOCK_PARAGRAPH = Pattern.compile("^p(\\d{1,2})$");
    private static final Pattern IMAGE_QUERY = Pattern.compile("[a-z0-9][a-z0-9 -]{2,79}");
    /** 事实强度词：草稿出现而证据卡 claim 没有时，说明把原文说满或说偏。 */
    private static final Pattern CLAIM_STRENGTH = Pattern.compile(
        "唯一|只有一个|只能|只要|全都|全部|所有|任何|必然|根本|完全|彻底|从未|毫无|绝不|永远"
            + "|只(?:给|剩|在|靠|把|按|对|做|认|算)|一定(?:能|会|是|得|不)");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final String PROFILE_SYSTEM = resource("/prompt/toutiao-article/account-profile.md");
    private static final String PLAN_SYSTEM = PROFILE_SYSTEM + "\n\n---\n\n" + resource("/prompt/toutiao-article/plan.md");
    private static final String PLAN_REPAIR_SYSTEM = resource("/prompt/toutiao-article/plan-repair.md");
    private static final String DRAFT_SYSTEM = PROFILE_SYSTEM + "\n\n---\n\n"
        + resource("/prompt/toutiao-article/writing-style.md")
        + "\n\n---\n\n" + resource("/prompt/toutiao-article/draft-contract.md");
    private static final String REVIEW_CORE = resource("/prompt/toutiao-article/editorial-review-core.md");
    private static final String LOCAL_REVIEW_ADDENDUM =
        resource("/prompt/toutiao-article/local-review-addendum.md");
    /** 每格式自己的编辑 rubric；与格式档案一一对应，缺文件时启动即失败而不是静默套通用标准。 */
    private static final Map<String, String> REVIEW_RUBRICS = rubrics();
    private static final String LOCAL_EDITORIAL_REPAIR_SYSTEM =
        resource("/prompt/toutiao-article/local-editorial-repair.md");
    private static final String LOCAL_NUMBER_REPAIR_SYSTEM =
        resource("/prompt/toutiao-article/local-number-repair.md");
    private static final String REPAIR_SYSTEM = resource("/prompt/toutiao-article/article-repair.md");
    private static final String RESEARCH_BRIEF_SYSTEM = resource("/prompt/toutiao-article/research-brief.md");
    static final String RESEARCH_BRIEF_PROMPT_VERSION = "research-brief-v1";

    private final OpenAiModelClient llm;
    private final ArticleImageSources images;
    private final int repairRounds;
    private final ArticleQualityGate quality = new ArticleQualityGate();
    private final ArticleClaimCompiler compiler = new ArticleClaimCompiler();
    /** 单测直接 new 时没有 Spring 配置，按默认窗口运行。 */
    @Autowired(required = false)
    private ArticleClaimProperties v2Policy;
    /** 账号文风只在配置了 ACTIVE 版本时注入提示词；单测不注入。 */
    @Autowired(required = false)
    private ArticleVoiceService voiceProfiles;
    /** 跨图文/Vibe 的版本化账号画像；一次 Run 只解析一次并冻结，单测不注入。 */
    @Autowired(required = false)
    private AccountProfileService accountProfiles;

    @Autowired
    ArticleAutoContent(OpenAiModelClient llm, ArticleImageSources images) {
        this(llm, images, REPAIR_ROUNDS);
    }

    ArticleAutoContent(OpenAiModelClient llm, ArticleImageSources images, int repairRounds) {
        this.llm = llm;
        this.images = images;
        this.repairRounds = Math.max(0, Math.min(5, repairRounds));
    }

    /** 以研究包为唯一写作输入：非新闻来源在证据闸落地前明确拒绝，不套新闻提示词。 */
    Result generate(String title, ArticleResearchPackage pkg, String bodySelector, String provider) {
        return generate(title, pkg, bodySelector, provider, null);
    }

    /** 自动槽位带上账号；数据集/趋势/知识包在对应专属证据闸落地前直接退稿，不生成正文。 */
    Result generate(String title, ArticleResearchPackage pkg, String bodySelector, String provider, String account) {
        if (pkg == null) throw denied("article_auto_package", "研究包为空");
        if (!SourceType.isNews(pkg.sourceType())) {
            throw denied("article_auto_source_unsupported:" + pkg.sourceType(),
                "该来源类型的正文写作证据闸尚未落地，不套用新闻提示词: " + pkg.sourceType());
        }
        if (!pkg.newsBodyReadable()) {
            throw denied("article_auto_body_unreadable", "新闻正文不可读: " + pkg.bodyStatus());
        }
        return generate(title, toLegacyBody(pkg), bodySelector, provider, account);
    }

    /**
     * 兼容适配器：旧 {@link NewsArticleBody} 入口。先落成新闻研究包，再进入同一写作路径；
     * 新链路应直接传 {@link ArticleResearchPackage}，此入口只服务尚未切换的旧调用方。
     */
    Result generate(String title, NewsArticleBody evidence, String bodySelector, String provider) {
        return generate(title, evidence, bodySelector, provider, null);
    }

    /** 自动槽位带上账号，按 ACTIVE 文风规则约束表达；没有配置时行为与旧链路一致。 */
    Result generate(String title, NewsArticleBody evidence, String bodySelector, String provider, String account) {
        PlanStage planned = planStage(title, evidence, bodySelector, account);
        JsonNode draft = draftStage(title, evidence, planned);
        // 旧入口仍是一条命令跑完；V3 DAG 会分别调用 planStage/draftStage/visualStage/auditStage。
        return auditStage(title, evidence, planned, draft, this::visualStage, provider);
    }

    /**
     * 策划阶段：冻结账号画像，产出编辑简报。
     *
     * <p>它不再负责写稿和搜图，V3 的 {@code editorial.plan} 节点直接消费本方法。
     */
    PlanStage planStage(String title, NewsArticleBody evidence, String selector, String account) {
        return planStage(title, evidence, selector, account, resolveFrozenProfile(account));
    }

    /** 使用调用方已冻结的画像执行策划，避免同一 Run 内重复解析出不同版本。 */
    PlanStage planStage(String title, NewsArticleBody evidence, String selector, String account,
                        AccountProfileSnapshot frozenProfile) {
        return planStage(title, evidence, selector, account, frozenProfile, ArticleFormatProfile.standard());
    }

    /** 使用冻结的账号画像与文章格式执行策划；格式选择在 Run 创建时已经固定。 */
    PlanStage planStage(String title, NewsArticleBody evidence, String selector, String account,
                        AccountProfileSnapshot frozenProfile, ArticleFormatProfile format) {
        return planStage(title, source(evidence, selector), account, frozenProfile, format);
    }

    /** 直接消费已冻结的研究语料（可能是多来源合并文本），避免重复抽取主来源。 */
    PlanStage planStage(String title, String source, String account, AccountProfileSnapshot frozenProfile,
                        ArticleFormatProfile format) {
        return planStage(title, source, null, account, frozenProfile, format);
    }

    /** 策划同时消费多来源研究简报：确认事实、冲突与推断只作为编辑依据，不替代原语料。 */
    PlanStage planStage(String title, String source, String researchBrief, String account,
                        AccountProfileSnapshot frozenProfile, ArticleFormatProfile format) {
        if (!MODEL.equals(llm.modelName())) throw denied("article_auto_model", "自动图文须使用批准的写作模型");
        ArticleFormatProfile effectiveFormat = format == null ? ArticleFormatProfile.standard() : format;
        String modelSource = sourceForModel(source);
        String planSystem = frozenProfile != null ? profileAware(PLAN_SYSTEM, frozenProfile) : PLAN_SYSTEM;
        planSystem = formatAware(planSystem, effectiveFormat);
        JsonNode plan = call(planSystem, planInput(title, modelSource, researchBrief, frozenProfile, effectiveFormat));
        dump("plan", plan);
        plan = ensurePlan(plan, source, effectiveFormat, frozenProfile);
        rankTitleCandidates(plan, source);
        freezeProfileIntoPlan(plan, frozenProfile);
        freezeFormatIntoPlan(plan, effectiveFormat);
        freezeCoverBrief(plan);
        return new PlanStage(plan, frozenProfile, account, source, modelSource, effectiveFormat);
    }

    /**
     * 多来源研究简报：模型只整理冻结语料里的事实与冲突，不补外部知识。
     *
     * <p>产物是结构化 JSON；计划阶段把它作为编辑依据。失败时不静默降级，
     * 否则“多来源研究”会退化成单来源改写而没有任何痕迹。
     */
    String researchBriefStage(String corpus, int sourceCount) {
        if (sourceCount < 1) throw new HeronBusinessException(409, "article_research_brief_empty", "研究简报缺少来源");
        String modelCorpus = corpus == null ? "" : corpus;
        int max = 26000;
        if (modelCorpus.length() > max) modelCorpus = modelCorpus.substring(0, max);
        JsonNode node = call(RESEARCH_BRIEF_SYSTEM, JSON.writeValueAsString(Map.of(
            "source_count", sourceCount, "corpus", modelCorpus)));
        return ArticleResearchBrief.from(node, sourceCount).toJson();
    }

    /**
     * 初稿阶段：只写正文和配图意图，不搜图、不做事实审核。
     *
     * <p>结构闸仍在写稿后立即执行；修复提示词只修结构，避免把图片可用性问题混进写稿阶段。
     */
    JsonNode draftStage(String title, NewsArticleBody evidence, PlanStage planned) {
        String draftSystem = planned.profile() != null
            ? profileAware(DRAFT_SYSTEM, planned.profile()) : voiceAware(DRAFT_SYSTEM, planned.account());
        draftSystem = formatAware(draftSystem, planned.format());
        // 2200-3000 字整篇重写单次约 1-3 分钟，5 轮修复加写稿与形状修复，10 分钟会在最后一轮被截断。
        var budget = new ModelBudget("draft.compose", 8, Duration.ofMinutes(20));
        JsonNode draft = call(draftSystem, JSON.writeValueAsString(Map.of(
            "topic", title, "brief", planned.plan(), "body", planned.modelSource())), budget);
        dump("draft", draft);
        String repairSystem = planned.profile() != null
            ? profileAware(REPAIR_SYSTEM, planned.profile()) : voiceAware(REPAIR_SYSTEM, planned.account());
        repairSystem = formatAware(repairSystem, planned.format());
        return ensureDraftShape(draft, planned, repairRounds, repairSystem, budget);
    }

    /** 视觉候选：按初稿的 image_query 搜图，返回按段落分组的候选；不做最终选图。 */
    Map<Integer, List<ArticleImageSources.Candidate>> visualStage(JsonNode draft, String provider) {
        return buildOffers(draft, provider);
    }

    /**
     * 质量审核：事实/编辑审核、质量闸、V2 编译与定向修复。
     *
     * <p>{@code visualPlanner} 由调用方提供：同一初稿复用已冻结候选，修复改动 image_query 时才重新搜图，
     * 避免审核阶段无条件重复图库调用。
     */
    /** 旧写稿入口保留原有整稿修复方式。 */
    private Result auditStage(String title, NewsArticleBody evidence, PlanStage planned, JsonNode draft,
                              VisualPlanner visualPlanner, String provider) {
        return auditStage(title, evidence, planned, draft, visualPlanner, provider, null);
    }

    private Result auditStage(String title, NewsArticleBody evidence, PlanStage planned, JsonNode draft,
                              VisualPlanner visualPlanner, String provider, List<String> frozenSources) {
        JsonNode plan = planned.plan();
        String source = planned.source();
        String modelSource = planned.modelSource();
        ArticleFormatProfile format = planned.format() == null
            ? ArticleFormatProfile.standard() : planned.format();
        String repairSystem = formatAware(planned.profile() != null
            ? profileAware(REPAIR_SYSTEM, planned.profile()) : voiceAware(REPAIR_SYSTEM, planned.account()), format);
        Map<Integer, List<ArticleImageSources.Candidate>> offers = Map.of();
        DraftResult result = null;
        JsonNode review = null;
        ArticleQualityGate.Report report = null;
        ArticleClaimCompiler.Compiled compiled = null;
        String failureCode = "article_auto_quality";
        ArrayNode localRepairs = frozenSources == null ? null : JSON.createArrayNode();
        // 一轮「审核 → 局部修订 → 复审」约 3-4 分钟；15 分钟只够 4 轮，常在最后一段修订时被截断。
        ModelBudget budget = localRepairs == null ? null : new ModelBudget("quality.audit", 12, Duration.ofMinutes(30));
        Set<RepairTarget> previousTargets = Set.of();
        Set<String> seenCandidates = new HashSet<>();
        Set<String> seenTitles = new HashSet<>();
        // 编辑分不足且没有可定位事实点时，只允许一次整稿修复兜底；用掉后仍不过线就停止。
        boolean editorialFallbackUsed = false;

        for (int round = 0; round <= repairRounds; round++) {
            if (localRepairs != null) {
                seenCandidates.add(draftFingerprint(draft));
                seenTitles.add(ArticleQualityGate.normalize(draft.path("title").asString("")));
            }
            List<String> issues = new ArrayList<>();
            // 数字闸失败时由异常带回段号与无依据的数字；其他失败保持为空，不走数字修订。
            NumberGateException numberGate = null;
            // 审核判负但没有 fact_findings 时，可定位到单个正文段的 must_fix 转成修订目标。
            List<ReviewTarget> reviewTargets = null;
            boolean titleRejected = false;
            // 搜图放在修复循环内：检索词在图库没有候选时退回让写稿模型换词，而不是整篇报废。
            try {
                offers = visualPlanner.acquire(draft, provider);
            } catch (HeronBusinessException e) {
                if (!e.getCode().startsWith("article_auto_")) throw e;
                failureCode = e.getCode();
                issues.add(e.getMessage());
            }
            if (issues.isEmpty()) {
                review = call(localRepairs == null ? reviewSystem(format) : localReviewSystem(format),
                    JSON.writeValueAsString(Map.of(
                        "body", modelSource, "brief", plan, "draft", draft, "offers", offersPayload(offers))), budget);
                dump("review-" + round, review);

                if (!review.path("pass").isBoolean()) {
                    failureCode = "article_auto_review_rejected";
                    issues.add("内容审核：模型返回缺少 pass 字段，无法解析");
                } else if (localRepairs != null && review.path("pass").asBoolean()
                    && !review.path("fact_findings").isEmpty()) {
                    failureCode = "article_auto_review_rejected";
                    issues.add("事实审核结论与阻断项不一致");
                } else if (!review.path("pass").asBoolean()) {
                    failureCode = "article_auto_review_rejected";
                    issues.addAll(reviewIssues(review));
                    reviewTargets = localReviewTargets(review);
                    titleRejected = "title".equals(review.path("part").asString(""))
                        && review.path("fact_findings").isEmpty();
                } else {
                    try {
                        result = materialize(draft, plan, review, source, offers, provider);
                        report = quality.evaluate(result.article(), plan, source, review, title, format.limits(), format.gate());
                        compiled = compiler.compile(evidence.url(), source, result.article(), plan, v2Options(format));
                        if (report.pass() && compiled.pass()) break;
                        if (!report.pass()) {
                            failureCode = "article_auto_quality";
                            issues.add(report.summary());
                            issues.addAll(report.hardViolations());
                            issues.addAll(report.mustFix());
                            issues.addAll(report.repairHints());
                        }
                        if (!compiled.pass()) {
                            // 质量分过线但事实链断裂时，用独立错误码把“写得好”与“有依据”分开。
                            if (report.pass()) failureCode = "article_auto_v2_gate";
                            log.info("图文 V2 未过 issues={}", compiled.gate().issues());
                            issues.add(compiled.gate().summary());
                            issues.addAll(compiled.gate().issues());
                            // 事实审核通过但 V2 报无据 Claim 时，review 不会给 fact_findings；
                            // 这里把无据 Claim 按 pN 块号映射回段落，交给单段修订，避免整节点停在“无阻断项”。
                            if (reviewTargets == null || reviewTargets.isEmpty()) {
                                reviewTargets = v2RepairTargets(compiled);
                            }
                        }
                    } catch (HeronBusinessException e) {
                        if (!e.getCode().startsWith("article_auto_")) throw e;
                        failureCode = e.getCode();
                        issues.add(e.getMessage());
                        issues.addAll(reviewIssues(review));
                        if (e instanceof NumberGateException number) {
                            numberGate = number;
                        }
                    }
                    if (reviewTargets == null) reviewTargets = localReviewTargets(review);
                }
            }

            if (issues.isEmpty()) issues.add("未通过发布前审核，但模型没有给出具体原因");
            String failure = "发布前闸：" + String.join("；", issues.stream().limit(6).toList());
            if (round == repairRounds) {
                if (localRepairs != null) {
                    log.info("图文局部修订停止 reason=budget_exhausted rounds={} gate={} draftSha={}",
                        round, failureCode, DigestUtil.sha256Hex(draft.toString()));
                }
                throw denied(failureCode, failure);
            }
            if (localRepairs != null) {
                String beforeSha = DigestUtil.sha256Hex(draft.toString());
                // 事实通过、只是编辑分或句长没过，且没有可单段定位的阻断：允许一次整稿定向修复。
                // hook 过低说明开头结构问题，不能靠一次整稿润色推断， weakest_paragraph 也不转成单段修订。
                if (!editorialFallbackUsed && numberGate == null && (reviewTargets == null || reviewTargets.isEmpty())
                    && !titleRejected && !hasHardBlock(report) && report != null && !report.pass()
                    && review != null && review.path("pass").asBoolean() && review.path("fact_findings").isEmpty()
                    && editorialWholeDraftEligible(review)) {
                    editorialFallbackUsed = true;
                    log.info("图文编辑分未过，整稿定向修复一次 round={} combined={} draftSha={}",
                        round + 1, report.combinedScore(), beforeSha);
                    draft = call(repairSystem, JSON.writeValueAsString(repairPayload(modelSource, plan, draft, issues, review)), budget);
                    draft = ensureDraftShape(draft, planned, 2, repairSystem, budget);
                    dump("draft-review-" + round, draft);
                    result = null;
                    report = null;
                    compiled = null;
                    continue;
                }
                LocalRepair repair;
                JsonNode repairCandidate = draft;
                try {
                    if (numberGate != null) {
                        repair = repairNumbers(draft, numberGate, previousTargets, budget);
                    } else if (reviewTargets != null && !reviewTargets.isEmpty() && !hasHardBlock(report)) {
                        repair = repairReviewTargets(draft, planned, reviewTargets, previousTargets, budget);
                    } else if (titleRejected) {
                        repair = repairTitle(draft, planned, seenTitles);
                    } else {
                        repair = repairFacts(review, draft, planned, frozenSources, previousTargets, budget);
                    }
                    repairCandidate = repair.draft();
                    rejectDraftShape(repairCandidate, plan, source, format);
                    if (seenCandidates.contains(draftFingerprint(repairCandidate))) {
                        throw localRepairStopped("修订回到了已经审核过的候选稿");
                    }
                } catch (HeronBusinessException e) {
                    if (e instanceof DraftParagraphException) {
                        log.info("图文局部修订后成稿契约未过，再走进度修订 round={} reason={}", round + 1, e.getMessage());
                        draft = ensureDraftShape(repairCandidate, planned, 2, repairSystem, budget);
                        continue;
                    }
                    log.info("图文局部修订停止 round={} gate={} reason={} draftSha={}",
                        round + 1, failureCode, e.getCode(), beforeSha);
                    if (!"article_auto_local_repair".equals(e.getCode())) throw e;
                    throw denied(failureCode, "局部修订停止：" + e.getMessage() + "；" + failure);
                }
                previousTargets = repair.targets();
                draft = repair.draft();
                recordLocalRepair(localRepairs, round + 1, beforeSha, repair);
                dump("draft-review-" + round, draft);
                result = null;
                report = null;
                compiled = null;
                continue;
            }
            log.info("图文第 {} 轮审核未过，进入定向修复 issues={} detail={}", round + 1, issues.size(), issues);
            List<String> repairIssues = new ArrayList<>(issues);
            if (issues.stream().anyMatch(item -> item.contains("正文") && item.contains("字"))) {
                repairIssues.add(bodyGap(draft, format));
            }
            draft = call(repairSystem, JSON.writeValueAsString(repairPayload(modelSource, plan, draft, repairIssues, review)));
            draft = ensureDraftShape(draft, planned, 1, repairSystem, null);
            dump("draft-review-" + round, draft);
            result = null;
            report = null;
            compiled = null;
        }

        boolean v2Blocked = compiled == null || !compiled.pass();
        if (result == null || report == null || !report.pass() || v2Blocked) {
            String reason;
            if (report == null) {
                reason = "未生成可发布稿件";
            } else if (compiled == null) {
                reason = report.summary() + "；" + String.join("；", report.repairHints());
            } else {
                reason = report.summary() + "；" + compiled.gate().summary()
                    + "；" + String.join("；", report.repairHints());
            }
            throw denied("article_auto_quality", "爆款质量闸：" + reason);
        }
        if (budget != null) budget.remaining();
        boolean polishApplied = false;
        if (localRepairs != null) {
            var refined = refinePassingDraft(draft, review, report, planned, source, modelSource, offers, provider,
                title, evidence, format, budget, localRepairs);
            if (refined != null) {
                draft = refined.draft();
                review = refined.review();
                result = refined.result();
                report = refined.report();
                compiled = refined.compiled();
                polishApplied = true;
            }
        }
        ObjectNode qualityReport = qualityReport(result.article(), plan, review, report, evidence, title, compiled);
        qualityReport.put("title_score", titleScore(draft.path("title").asString(""),
            draft.path("title_formula").asString(""), review.path("title_quote").asString(""), source));
        qualityReport.put("format_profile_id", format.id());
        qualityReport.put("format_profile_version", format.version());
        qualityReport.put("format_profile_hash", format.contentHash());
        if (localRepairs != null) {
            qualityReport.set("local_repairs", localRepairs);
            qualityReport.put("local_repair_stop", "content_gates_passed");
            qualityReport.put("polish_applied", polishApplied);
        }
        if (planned.profile() != null) {
            qualityReport.put("account_profile_version", planned.profile().version());
            qualityReport.put("account_profile_hash", planned.profile().contentHash());
        }
        return new Result(result.article(), result.picks(), result.reviewQuote(), qualityReport, compiled);
    }

    /** 六阶段图审核使用已冻结的语料和视觉候选。 */
    Result auditStage(String title, NewsArticleBody evidence, PlanStage planned, JsonNode draft,
                      Map<Integer, List<ArticleImageSources.Candidate>> frozenOffers, String provider,
                      List<String> frozenSources) {
        return auditStage(title, evidence, planned, draft, (candidate, source) -> frozenOffers, provider,
            List.copyOf(frozenSources));
    }

    /**
     * 事实修订：能整句替换的直接打补丁；审稿给的是改写、句子碎片或引证不可定位时，
     * 按该段证据卡整段重写，避免因补丁形状不合规而整轮停机。
     */
    private LocalRepair repairFacts(JsonNode review, JsonNode draft, PlanStage planned,
                                    List<String> frozenSources, Set<RepairTarget> previousTargets, ModelBudget budget) {
        JsonNode findings = review == null ? JSON.nullNode() : review.path("fact_findings");
        if (!(draft instanceof ObjectNode original) || review == null || !review.path("pass").isBoolean()
            || review.path("pass").asBoolean() || Set.of("title", "image").contains(review.path("part").asString(""))
            || !findings.isArray() || findings.isEmpty() || findings.size() > 6) {
            throw localRepairStopped("没有可定位到正文单句的事实阻断项");
        }
        var byParagraph = new LinkedHashMap<Integer, List<JsonNode>>();
        for (JsonNode finding : findings) {
            int paragraph = repairParagraph(draft, finding.path("paragraph"));
            byParagraph.computeIfAbsent(paragraph, key -> new ArrayList<>()).add(finding);
        }
        var patches = new ArrayList<SentencePatch>();
        var rewritten = new LinkedHashMap<Integer, List<JsonNode>>();
        var rejectedTargets = new LinkedHashSet<RepairTarget>();
        var revisedTargets = new LinkedHashSet<RepairTarget>();
        for (var entry : byParagraph.entrySet()) {
            int paragraph = entry.getKey();
            String text = draft.path("paragraphs").get(paragraph - 1).path("text").asString("");
            var local = new ArrayList<SentencePatch>();
            var localRejected = new ArrayList<RepairTarget>();
            var localRevised = new ArrayList<RepairTarget>();
            boolean direct = true;
            for (JsonNode finding : entry.getValue()) {
                String before = repairText(finding.path("draft"));
                String after = repairText(finding.path("fix")).strip();
                int start = uniqueOffset(text, before);
                if (start < 0 || !wholeSentenceAt(text, start, before) || !wholeSentenceAt(after, 0, after)
                    || ArticleQualityGate.normalize(before).equals(ArticleQualityGate.normalize(after))
                    || !NumericTokens.unsupported(after, cardQuote(planned.plan(),
                        cardIndex(draft.path("paragraphs"), paragraph))).isEmpty()) {
                    direct = false;
                    break;
                }
                EvidenceSpan evidence;
                try {
                    evidence = locateRepairEvidence(frozenSources, repairText(finding.path("source")), paragraph);
                } catch (HeronBusinessException e) {
                    direct = false;
                    break;
                }
                int end = start + before.length();
                if (local.stream().anyMatch(p -> p.start() < end && start < p.end())) {
                    direct = false;
                    break;
                }
                local.add(new SentencePatch(paragraph, start, end, after));
                localRejected.add(new RepairTarget(paragraph, before, evidence));
                localRevised.add(new RepairTarget(paragraph, after, evidence));
            }
            if (direct) {
                patches.addAll(local);
                rejectedTargets.addAll(localRejected);
                revisedTargets.addAll(localRevised);
                continue;
            }
            boolean anchored = entry.getValue().stream()
                .anyMatch(finding -> text.contains(repairText(finding.path("draft"))));
            if (!anchored) {
                throw localRepairStopped("第 " + paragraph + " 段找不到审稿标注的原句");
            }
            rewritten.put(paragraph, entry.getValue());
            var target = new RepairTarget(paragraph, findingsSignature(entry.getValue()), null);
            rejectedTargets.add(target);
            revisedTargets.add(target);
        }

        requireRepairProgress(rejectedTargets, previousTargets);
        ObjectNode candidate = original.deepCopy();
        for (var entry : rewritten.entrySet()) {
            int paragraph = entry.getKey();
            String after = rewriteParagraphForFacts(draft, planned, paragraph, entry.getValue(), budget);
            ((ObjectNode) candidate.path("paragraphs").get(paragraph - 1)).put("text", after);
        }
        return new LocalRepair(applySentencePatches(candidate, patches), "FACT", revisedTargets);
    }

    /** 整段重写用这次审稿的改法做进度指纹；下一轮同样的改法还在，就说明没有进展。 */
    private static String findingsSignature(List<JsonNode> findings) {
        var parts = new ArrayList<String>();
        for (JsonNode finding : findings) {
            String fix = repairText(finding.path("fix")).strip();
            parts.add(fix.isBlank() ? repairText(finding.path("draft")).strip() : fix);
        }
        return ArticleQualityGate.normalize(String.join("；", parts));
    }

    /** 把事实反馈作为编辑资料；真正的事实边界仍是冻结卡。 */
    private String rewriteParagraphForFacts(JsonNode draft, PlanStage planned, int paragraph, List<JsonNode> findings,
                                            ModelBudget budget) {
        ObjectNode input = paragraphRepairInput(draft, planned, paragraph, findingsSignature(findings));
        var details = input.putArray("findings");
        for (JsonNode finding : findings) {
            details.addObject().put("draft", repairText(finding.path("draft")))
                .put("source", repairText(finding.path("source")))
                .put("fix", repairText(finding.path("fix")));
        }
        return rewriteParagraph(planned, input, budget);
    }

    private ObjectNode paragraphRepairInput(JsonNode draft, PlanStage planned, int paragraph, String issue) {
        JsonNode card = planned.plan().path("evidence_cards").path(cardIndex(draft.path("paragraphs"), paragraph) - 1);
        if (!card.isObject() || repairText(card.path("quote")).isBlank()) {
            throw localRepairStopped("第 " + paragraph + " 段没有可用的证据卡");
        }
        var parts = draft.path("paragraphs");
        var input = JSON.createObjectNode().put("paragraph", paragraph)
            .put("text", parts.path(paragraph - 1).path("text").asString(""))
            .put("previous", paragraph > 1 ? parts.path(paragraph - 2).path("text").asString("") : "")
            .put("next", parts.path(paragraph).path("text").asString(""))
            .put("issue", issue).put("title", draft.path("title").asString(""))
            .put("promise", planned.plan().path("promise").asString(""))
            .put("ending_question", planned.plan().path("ending_question").asString(""));
        input.set("evidence_card", card);
        return input;
    }

    /** 不把不合规段落写回候选；只对明确的段内闸失败，带上原因从同一基稿补试一次。 */
    private String rewriteParagraph(PlanStage planned, ObjectNode input, ModelBudget budget) {
        int paragraph = input.path("paragraph").asInt();
        String before = input.path("text").asString();
        String issue = input.path("issue").asString();
        JsonNode card = input.path("evidence_card");
        String system = planned.profile() == null ? voiceAware(LOCAL_EDITORIAL_REPAIR_SYSTEM, planned.account())
            : profileAware(LOCAL_EDITORIAL_REPAIR_SYSTEM, planned.profile());
        for (int attempt = 1; ; attempt++) {
            JsonNode output = call(system, input.toString(), budget);
            String after = repairText(output.path("text")).strip();
            if (!output.isObject() || output.size() != 1 || after.isBlank()
                || ArticleQualityGate.normalize(before).equals(ArticleQualityGate.normalize(after))) {
                throw localRepairStopped("第 " + paragraph + " 段未返回有变化的单段正文");
            }
            var violations = paragraphTextIssues(paragraph, after, card, planned.source());
            if (violations.isEmpty()) return after;
            String reason = String.join("；", violations);
            log.info("图文修订候选丢弃 paragraph={} attempt={} beforeSha={} candidateSha={} reason={}",
                paragraph, attempt, DigestUtil.sha256Hex(before), DigestUtil.sha256Hex(after), reason);
            if (attempt == 2) throw localRepairStopped(reason);
            input.put("issue", issue + "；上次候选未过闸：" + reason + "。从最初段落重新修订。");
            // 回退时不给模型再次抄入被拒的审稿改法。
            input.remove("findings");
        }
    }

    /** 数字闸的局部修订只替换含无依据数字的整句。先定位，再调用；修完仍用原证据卡校验。 */
    private LocalRepair repairNumbers(JsonNode draft, NumberGateException gate, Set<RepairTarget> previousTargets,
                                      ModelBudget budget) {
        if (!(draft instanceof ObjectNode original)) {
            throw localRepairStopped("初稿不可用于数字修订");
        }
        int paragraph = repairParagraph(draft, gate.paragraph());
        String text = draft.path("paragraphs").get(paragraph - 1).path("text").asString("");
        String quote = gate.quote();
        var patches = new ArrayList<SentencePatch>();
        var rejectedTargets = new LinkedHashSet<RepairTarget>();
        var revisedTargets = new LinkedHashSet<RepairTarget>();
        BreakIterator boundary = BreakIterator.getSentenceInstance(Locale.CHINESE);
        boundary.setText(text);
        for (int start = boundary.first(), end = boundary.next(); end != BreakIterator.DONE;
             start = end, end = boundary.next()) {
            int from = start;
            int to = end;
            while (from < to && Character.isWhitespace(text.charAt(from))) from++;
            while (to > from && Character.isWhitespace(text.charAt(to - 1))) to--;
            String sentence = text.substring(from, to);
            if (NumericTokens.unsupported(sentence, quote).isEmpty()) continue;
            if (patches.size() >= 3) {
                throw localRepairStopped("第 " + paragraph + " 段无依据数字涉及过多句子");
            }
            patches.add(new SentencePatch(paragraph, from, to, sentence));
            rejectedTargets.add(new RepairTarget(paragraph, sentence, null));
        }
        if (patches.isEmpty()) {
            throw localRepairStopped("第 " + paragraph + " 段没有可定位的无依据数字");
        }
        requireRepairProgress(rejectedTargets, previousTargets);
        for (int i = 0; i < patches.size(); i++) {
            var patch = patches.get(i);
            String after = rewriteNumberSentence(paragraph, patch.replacement(), quote, budget);
            patches.set(i, new SentencePatch(paragraph, patch.start(), patch.end(), after));
            revisedTargets.add(new RepairTarget(paragraph, after, null));
        }
        return new LocalRepair(applySentencePatches(original.deepCopy(), patches), "NUMBER", revisedTargets);
    }

    /**
     * 审核判负但没有 fact_findings 时，把能定位到单个正文段的阻断项转成修订目标。
     *
     * <p>优先读审稿给出的结构化 repair_targets；没有时退回 must_fix 里以“第 N 段”开头的条目。
     * 标题、段序、图位或全篇性问题没有段号，保持阻塞，不在这里硬拗。</p>
     */
    private static List<ReviewTarget> localReviewTargets(JsonNode review) {
        if (review == null || !review.path("fact_findings").isEmpty()
            || Set.of("title", "image").contains(review.path("part").asString(""))) {
            return List.of();
        }
        var targets = new ArrayList<ReviewTarget>();
        var structured = review.path("quality").path("repair_targets");
        if (structured.isArray() && !structured.isEmpty()) {
            for (JsonNode item : structured) {
                if (targets.size() >= 4) break;
                addTarget(targets, item);
            }
            return targets;
        }
        JsonNode single = review.path("quality").path("repair_target");
        if (single.isObject()) {
            addTarget(targets, single);
            return targets;
        }
        var fixes = review.path("quality").path("must_fix");
        if (fixes.isArray()) {
            for (JsonNode fix : fixes) {
                if (targets.size() >= 4) break;
                String value = fix.isString() ? fix.asString().strip() : "";
                var matcher = MUST_FIX_PARAGRAPH.matcher(value);
                if (!matcher.find()) continue;
                int paragraph = Integer.parseInt(matcher.group(1));
                if (hasTarget(targets, paragraph)) continue;
                targets.add(new ReviewTarget(paragraph, truncatedReason(value)));
            }
        }
        return targets;
    }

    private static void addTarget(List<ReviewTarget> targets, JsonNode item) {
        int paragraph = item.path("paragraph").isIntegralNumber() ? item.path("paragraph").asInt() : 0;
        String reason = repairText(item.path("reason")).strip();
        if (paragraph < 1 || reason.isBlank() || hasTarget(targets, paragraph)) return;
        targets.add(new ReviewTarget(paragraph, truncatedReason(reason)));
    }

    private static boolean hasTarget(List<ReviewTarget> targets, int paragraph) {
        return targets.stream().anyMatch(target -> target.paragraph() == paragraph);
    }

    /** 把 V2 无据 Claim 按块号映射成单段修复目标；块级覆盖 Claim 属于覆盖指标，不驱动改写。 */
    private static List<ReviewTarget> v2RepairTargets(ArticleClaimCompiler.Compiled compiled) {
        if (compiled == null || compiled.pass() || compiled.ledger() == null) return List.of();
        var targets = new ArrayList<ReviewTarget>();
        for (ArticleClaim claim : compiled.ledger().claims()) {
            if (claim.supported() || ArticleClaim.TYPE_BLOCK_COVERAGE.equals(claim.type())) continue;
            var matcher = BLOCK_PARAGRAPH.matcher(claim.blockId());
            if (!matcher.matches()) continue;
            int paragraph = Integer.parseInt(matcher.group(1));
            if (hasTarget(targets, paragraph)) continue;
            String reason = "V2 无据 Claim「" + claim.text() + "」"
                + (claim.issue().isBlank() ? "" : "（" + claim.issue() + "）")
                + "；删除该主张，或改成本段证据卡能支持的说法，不要新增事实";
            targets.add(new ReviewTarget(paragraph, truncatedReason(reason)));
            if (targets.size() >= 4) break;
        }
        return targets;
    }

    private static String truncatedReason(String value) {
        return value.length() > 240 ? value.substring(0, 240) : value;
    }

    /** 先校验全部目标及上轮进展，再逐段修订；全部通过确定性闸后才整稿复审。 */
    private LocalRepair repairReviewTargets(JsonNode draft, PlanStage planned,
                                            List<ReviewTarget> reviewTargets, Set<RepairTarget> previousTargets,
                                            ModelBudget budget) {
        if (!(draft instanceof ObjectNode original)) {
            throw localRepairStopped("初稿不可用于单段修订");
        }
        List<ObjectNode> inputs = new ArrayList<>();
        Set<RepairTarget> targets = new LinkedHashSet<>();
        for (ReviewTarget target : reviewTargets) {
            int paragraph = repairParagraph(draft, target.paragraph());
            inputs.add(paragraphRepairInput(draft, planned, paragraph, target.reason()));
            targets.add(new RepairTarget(paragraph, ArticleQualityGate.normalize(target.reason()), null));
        }
        requireRepairProgress(targets, previousTargets);
        ObjectNode candidate = original.deepCopy();
        for (ObjectNode input : inputs) {
            int paragraph = input.path("paragraph").asInt();
            String after = rewriteParagraph(planned, input, budget);
            ((ObjectNode) candidate.path("paragraphs").get(paragraph - 1)).put("text", after);
        }
        return new LocalRepair(candidate, "EDITORIAL", targets);
    }

    /** 只接受一条有实质变化、且数字均能在原证据中定位的替换句。 */
    private String rewriteNumberSentence(int paragraph, String sentence, String quote, ModelBudget budget) {
        var input = JSON.createObjectNode().put("paragraph", paragraph).put("sentence", sentence).put("evidence_quote", quote);
        NumericTokens.unsupported(sentence, quote).forEach(input.putArray("unsupported_numbers")::add);
        JsonNode output = call(LOCAL_NUMBER_REPAIR_SYSTEM, input.toString(), budget);
        String after = repairText(output.path("text")).strip();
        if (!output.isObject() || output.size() != 1 || after.isBlank()
            || !wholeSentenceAt(after, 0, after)
            || ArticleQualityGate.normalize(sentence).equals(ArticleQualityGate.normalize(after))) {
            throw localRepairStopped("第 " + paragraph + " 段未返回有变化的完整单句");
        }
        var unsupported = NumericTokens.unsupported(after, quote);
        if (!unsupported.isEmpty()) {
            throw localRepairStopped("第 " + paragraph + " 段修订后仍有无依据数字「" + String.join("、", unsupported) + "」");
        }
        return after;
    }

    /** 逆序应用整句替换，避免前一项替换改变后一项的偏移。 */
    private static ObjectNode applySentencePatches(ObjectNode candidate, List<SentencePatch> patches) {
        patches.sort(Comparator.comparingInt(SentencePatch::start).reversed());
        for (SentencePatch patch : patches) {
            var part = (ObjectNode) candidate.path("paragraphs").get(patch.paragraph() - 1);
            String text = part.path("text").asString();
            String revised = text.substring(0, patch.start()) + patch.replacement() + text.substring(patch.end());
            if (!wholeSentenceAt(revised, patch.start(), patch.replacement())) {
                throw localRepairStopped("第 " + patch.paragraph() + " 段替换句破坏了相邻句边界");
            }
            part.put("text", revised);
        }
        return candidate;
    }

    private static String draftFingerprint(JsonNode draft) {
        return DigestUtil.sha256Hex(ArticleQualityGate.normalize(draft.toString()));
    }

    /** 段落绑定的证据卡序号；短段结构下一张卡可展开多段，卡号来自段落自身，缺失时退到段号。 */
    private static int cardIndex(JsonNode paragraphs, int paragraph) {
        if (paragraphs == null || !paragraphs.isArray() || paragraph < 1 || paragraph > paragraphs.size()) return paragraph;
        int card = paragraphs.get(paragraph - 1).path("card").asInt(0);
        return card > 0 ? card : paragraph;
    }

    private static String cardQuote(JsonNode plan, int card) {
        return plan.path("evidence_cards").path(card - 1).path("quote").asString("");
    }

    /** 按真实来源和位置绑定证据，复审缩短引文时仍能识别同一处阻断。 */
    private static EvidenceSpan locateRepairEvidence(List<String> frozenSources, String quote, int paragraph) {
        int length = ArticleQualityGate.codePoints(quote);
        EvidenceSpan match = null;
        if (!quote.isBlank() && length >= 12 && length <= 80) {
            for (int i = 0; i < frozenSources.size(); i++) {
                String source = frozenSources.get(i);
                int start = source.indexOf(quote);
                if (start < 0) continue;
                if (match != null || source.lastIndexOf(quote) != start) {
                    throw localRepairStopped("第 " + paragraph + " 段原文引证定位不唯一");
                }
                match = new EvidenceSpan(i, start, start + quote.length());
            }
        }
        if (match == null) {
            throw localRepairStopped("第 " + paragraph + " 段原文引证缺失、过短或过长");
        }
        return match;
    }

    /**
     * 标题被退时，从策划冻结的候选里换一条同样有原文依据的标题，再整稿复审。
     *
     * <p>候选已由策划闸校验过长度、公式与引文定位，这里只做确定性选择，不调模型。</p>
     */
    private static LocalRepair repairTitle(JsonNode draft, PlanStage planned, Set<String> seenTitles) {
        if (!(draft instanceof ObjectNode original)) {
            throw localRepairStopped("初稿不是可修订对象");
        }
        var titles = planned.plan().path("title_candidates");
        if (!titles.isArray() || titles.isEmpty()) {
            throw localRepairStopped("策划没有可替换的标题候选");
        }
        JsonNode pick = null;
        for (JsonNode item : titles) {
            String text = item.path("text").asString("").strip();
            int length = ArticleQualityGate.codePoints(text);
            if (text.isBlank() || seenTitles.contains(ArticleQualityGate.normalize(text)) || length < 18 || length > 30
                || !TITLE_FORMULAS.contains(item.path("formula").asString(""))
                || !ArticleQualityGate.supportsQuote(planned.source(), item.path("evidence_quote").asString(""))) {
                continue;
            }
            pick = item;
            break;
        }
        if (pick == null) throw localRepairStopped("没有可替代且引文可定位的标题候选");
        String next = pick.path("text").asString("").strip();
        Set<RepairTarget> targets = Set.of(new RepairTarget(0, ArticleQualityGate.normalize(next), null));
        ObjectNode candidate = original.deepCopy();
        candidate.put("title", next);
        if (candidate.has("title_formula")) candidate.put("title_formula", pick.path("formula").asString(""));
        return new LocalRepair(candidate, "TITLE", targets);
    }

    /** 结构类硬闸失败不能靠单段修订绕过：先处理硬阻断，再谈编辑修订。 */
    private static boolean hasHardBlock(ArticleQualityGate.Report report) {
        return report != null && !report.pass() && !report.hardViolations().isEmpty();
    }

    /** 整稿编辑兜底只处理句长/可读性类扣分；hook 太差需要重策划开头，不在这里猜。 */
    private static boolean editorialWholeDraftEligible(JsonNode review) {
        int hook = review.path("quality").path("hook").asInt(-1);
        return hook >= 0 && Math.min(10, hook) >= 6;
    }

    private static void requireRepairProgress(Set<RepairTarget> targets, Set<RepairTarget> previousTargets) {
        if (!previousTargets.isEmpty() && previousTargets.stream().allMatch(previous ->
            targets.stream().anyMatch(previous::sameBlocker))) {
            throw localRepairStopped("上轮修订的阻断项仍未解除");
        }
    }

    private static int repairParagraph(JsonNode draft, JsonNode number) {
        return repairParagraph(draft, number.isIntegralNumber() && number.canConvertToInt() ? number.asInt() : 0);
    }

    private static int repairParagraph(JsonNode draft, int paragraph) {
        JsonNode parts = draft.path("paragraphs");
        if (!parts.isArray() || paragraph < 1 || paragraph > parts.size()) {
            throw localRepairStopped("缺少合法的正文段号");
        }
        JsonNode part = parts.get(paragraph - 1);
        // 卡号只要求落在冻结卡范围内：短段结构下多段共用一张卡，不再要求段号等于卡号。
        if (!part.isObject() || part.path("card").asInt(0) < 1 || repairText(part.path("text")).isBlank()) {
            throw localRepairStopped("第 " + paragraph + " 段未绑定证据卡或正文");
        }
        return paragraph;
    }

    private static String repairText(JsonNode node) {
        return node.isString() ? node.asString() : "";
    }

    private static int uniqueOffset(String text, String match) {
        int start = match.isBlank() ? -1 : text.indexOf(match);
        return start >= 0 && start == text.lastIndexOf(match) ? start : -1;
    }

    private static boolean wholeSentenceAt(String text, int offset, String sentence) {
        if (offset < 0 || sentence.isBlank() || sentence.indexOf('\n') >= 0 || sentence.indexOf('\r') >= 0) return false;
        BreakIterator boundary = BreakIterator.getSentenceInstance(Locale.CHINESE);
        boundary.setText(text);
        for (int start = boundary.first(), end = boundary.next(); end != BreakIterator.DONE;
             start = end, end = boundary.next()) {
            if (offset >= start && offset < end) return sentence.equals(text.substring(start, end).strip());
        }
        return false;
    }

    private static HeronBusinessException localRepairStopped(String reason) {
        return denied("article_auto_local_repair", reason);
    }

    /** 句长闸的最差档边界；超过就值得拆句，但不单独阻断发布。 */
    private static final int MAX_SENTENCE_CHARS = 65;
    private static final int MAX_PARAGRAPH_AVERAGE = 34;
    private static final int POLISH_TARGETS = 4;

    /**
     * 成稿已过闸后的一次润色：句长过长的段落与审稿 polish 里定位到段落的建议，转成单段修订。
     * 润色稿必须重新通过事实审核、质量闸和 V2 门禁才采用，否则保留原过线稿。
     */
    private Refined refinePassingDraft(JsonNode draft, JsonNode review, ArticleQualityGate.Report report,
                                       PlanStage planned, String source,
                                       String modelSource, Map<Integer, List<ArticleImageSources.Candidate>> offers,
                                       String provider, String title, NewsArticleBody evidence,
                                       ArticleFormatProfile format, ModelBudget budget, ArrayNode localRepairs) {
        JsonNode plan = planned.plan();
        // 只有整篇句长落在最差档时才值得逐段拆句；0.6 档已经可读，不为它多花一次模型往返。
        boolean rhythm = report.checks().stream()
            .anyMatch(check -> "sentence_length".equals(check.id()) && check.value() == 0);
        List<ReviewTarget> targets = new ArrayList<>(rhythm ? rhythmTargets(draft) : List.of());
        for (ReviewTarget target : polishTargets(review)) {
            if (targets.size() >= POLISH_TARGETS) break;
            if (!hasTarget(targets, target.paragraph())) targets.add(target);
        }
        if (targets.isEmpty()) return null;
        String beforeSha = DigestUtil.sha256Hex(draft.toString());
        try {
            LocalRepair repair = repairReviewTargets(draft, planned, targets, Set.of(), budget);
            rejectDraftShape(repair.draft(), plan, source, format);
            if (draftFingerprint(repair.draft()).equals(draftFingerprint(draft))) return null;
            JsonNode nextReview = call(localReviewSystem(format), JSON.writeValueAsString(Map.of(
                "body", modelSource, "brief", plan, "draft", repair.draft(), "offers", offersPayload(offers))), budget);
            if (!nextReview.path("pass").isBoolean() || !nextReview.path("pass").asBoolean()
                || !nextReview.path("fact_findings").isEmpty()) {
                log.info("成稿润色未采用：复审未通过 draftSha={}", beforeSha);
                return null;
            }
            DraftResult nextResult = materialize(repair.draft(), plan, nextReview, source, offers, provider);
            var nextReport = quality.evaluate(nextResult.article(), plan, source, nextReview, title, format.limits(), format.gate());
            var nextCompiled = compiler.compile(evidence.url(), source, nextResult.article(), plan, v2Options(format));
            if (!nextReport.pass() || !nextCompiled.pass()) {
                log.info("成稿润色未采用：复审后未过闸 report={} v2={}",
                    nextReport.summary(), nextCompiled.gate().summary());
                return null;
            }
            recordLocalRepair(localRepairs, repairRounds + 1, beforeSha,
                new LocalRepair(repair.draft(), "POLISH", repair.targets()));
            return new Refined(repair.draft(), nextReview, nextResult, nextReport, nextCompiled);
        } catch (HeronBusinessException e) {
            log.info("成稿润色未采用 reason={}", e.getMessage());
            return null;
        }
    }

    /**
     * 最长句超过最差档边界的段落，转成“只拆句、不改事实”的单段修订目标；先修最长的那几段。
     *
     * <p>只按最长句判定：平均句长偏高在短段结构里很常见，逐段返工既贵又会把正常段落改乱。</p>
     */
    private static List<ReviewTarget> rhythmTargets(JsonNode draft) {
        var candidates = new ArrayList<Map.Entry<ReviewTarget, Integer>>();
        var paragraphs = draft.path("paragraphs");
        for (int i = 0; i < paragraphs.size(); i++) {
            List<Integer> lengths = ArticleQualityGate.sentenceLengths(paragraphs.get(i).path("text").asString(""));
            if (lengths.isEmpty()) continue;
            int max = lengths.stream().mapToInt(Integer::intValue).max().orElse(0);
            if (max <= MAX_SENTENCE_CHARS) continue;
            int average = (int) Math.round(lengths.stream().mapToInt(Integer::intValue).average().orElse(0));
            String reason = "第 " + (i + 1) + " 段句长过长（平均 " + average + " 字，最长 " + max + " 字）："
                + "把长句拆成短句，一句只说一件事；不新增、不删除事实、数字和引语，不改变结论强度";
            candidates.add(Map.entry(new ReviewTarget(i + 1, truncatedReason(reason)), max));
        }
        candidates.sort(Map.Entry.<ReviewTarget, Integer>comparingByValue().reversed());
        return candidates.stream().limit(POLISH_TARGETS).map(Map.Entry::getKey).toList();
    }

    /** 审稿 polish 里以「第 N 段」开头的建议可以单独修一段；其余建议不猜位置。 */
    private static List<ReviewTarget> polishTargets(JsonNode review) {
        var targets = new ArrayList<ReviewTarget>();
        if (review == null) return targets;
        for (JsonNode item : review.path("quality").path("polish")) {
            if (targets.size() >= POLISH_TARGETS) break;
            String value = item.isString() ? item.asString().strip() : "";
            var matcher = MUST_FIX_PARAGRAPH.matcher(value);
            if (!matcher.find()) continue;
            int paragraph = Integer.parseInt(matcher.group(1));
            if (hasTarget(targets, paragraph)) continue;
            targets.add(new ReviewTarget(paragraph, truncatedReason(
                "润色：" + value + "；只调整措辞、断句和节奏，不改事实、数字与结论")));
        }
        return targets;
    }

    private record Refined(JsonNode draft, JsonNode review, DraftResult result,
                           ArticleQualityGate.Report report, ArticleClaimCompiler.Compiled compiled) { }

    private static void recordLocalRepair(ArrayNode trace, int round, String beforeSha, LocalRepair repair) {
        String afterSha = DigestUtil.sha256Hex(repair.draft().toString());
        List<Integer> paragraphs = repair.targets().stream().map(RepairTarget::paragraph).distinct().sorted().toList();
        ObjectNode step = trace.addObject().put("round", round).put("kind", repair.kind())
            .put("beforeSha256", beforeSha).put("afterSha256", afterSha).put("visualResearched", false);
        var nodes = step.putArray("paragraphs");
        paragraphs.forEach(nodes::add);
        log.info("图文局部修订待复审 round={} kind={} paragraphs={} beforeSha={} afterSha={} visualResearched=false",
            round, repair.kind(), paragraphs, beforeSha, afterSha);
    }

    /** 数字闸失败：保留段号供局部修订定位；对外仍是内容审核闸的同一错误码与文案。 */
    private static final class NumberGateException extends HeronBusinessException {
        @java.io.Serial
        private static final long serialVersionUID = 1L;
        private final int paragraph;
        private final String quote;

        NumberGateException(String message, int paragraph, String quote) {
            super(409, "article_auto_review_rejected", message);
            this.paragraph = paragraph;
            this.quote = quote;
        }

        int paragraph() {
            return paragraph;
        }

        String quote() {
            return quote;
        }
    }

    private record RepairTarget(int paragraph, String text, EvidenceSpan evidence) {
        boolean sameBlocker(RepairTarget other) {
            if (paragraph != other.paragraph || !text.equals(other.text)) return false;
            if (evidence == null || other.evidence == null) return evidence == other.evidence;
            return evidence.source() == other.evidence.source()
                && evidence.start() < other.evidence.end() && other.evidence.start() < evidence.end();
        }
    }

    private record EvidenceSpan(int source, int start, int end) { }

    private record ReviewTarget(int paragraph, String reason) { }

    private record SentencePatch(int paragraph, int start, int end, String replacement) { }

    private record LocalRepair(ObjectNode draft, String kind, Set<RepairTarget> targets) { }

    /** 策划案只修可修的引文/标题问题；题材不被看好时直接退稿，不硬拗。 */
    private JsonNode ensurePlan(JsonNode plan, String source, ArticleFormatProfile format, AccountProfileSnapshot profile) {
        String repairSystem = formatAware(profile == null ? PLAN_REPAIR_SYSTEM : profileAware(PLAN_REPAIR_SYSTEM, profile), format);
        for (int round = 0; ; round++) {
            try {
                validatePlan(plan, source, format);
                return plan;
            } catch (HeronBusinessException e) {
                // 一轮修复只处理一句被点名的原因；标题候选有 6-8 条，给足三轮，
                // 否则第 4 条候选出错时会在正文还没开始前就退稿。
                if (!"article_auto_plan".equals(e.getCode()) || round >= 3) throw e;
                log.info("图文策划未过，进入定向修复：{}", e.getMessage());
                JsonNode repaired = call(repairSystem, JSON.writeValueAsString(Map.of(
                    "body", source, "brief", plan, "issues", List.of(e.getMessage()))));
                // 修复只许改被点名的问题：已经通过选题闸的 category / 潜力分被模型顺手改掉，
                // 会从选题闸直接退稿，而这一轮本该只修标题或证据卡。
                if (repaired instanceof ObjectNode object) {
                    if (TOPICS.contains(plan.path("category").asString(""))) {
                        object.set("category", plan.path("category"));
                    }
                    if (plan.path("viral_potential").asInt(0) >= 7) {
                        object.set("viral_potential", plan.path("viral_potential"));
                    }
                }
                plan = repaired;
                dump("plan-repair-" + round, plan);
            }
        }
    }

    private JsonNode ensureDraftShape(JsonNode draft, PlanStage planned, int maxRounds, String repairSystem, ModelBudget budget) {
        ArticleFormatProfile effectiveFormat = planned.format() == null ? ArticleFormatProfile.standard() : planned.format();
        Set<String> seenCandidates = new HashSet<>();
        for (int round = 0; ; round++) {
            try {
                rejectDraftShape(draft, planned.plan(), planned.source(), effectiveFormat);
                if (budget != null) budget.remaining();
                return draft;
            } catch (HeronBusinessException e) {
                if (round >= maxRounds || !seenCandidates.add(draftFingerprint(draft))
                    || "article_auto_topic".equals(e.getCode())) throw e;
                log.info("图文初稿未过闸，进入定向修复 round={} code={} reason={}", round + 1, e.getCode(), e.getMessage());
                var issues = new ArrayList<String>();
                if (e instanceof DraftParagraphException paragraphErrors) {
                    paragraphErrors.issues().values().forEach(issues::addAll);
                } else {
                    issues.add(e.getMessage());
                }
                issues.add("必须满足：" + shapeRule(effectiveFormat) + "保留策划锁定的段卡、标题及结尾问题。"
                    + "数字只能来自本段证据卡，标题数字逐字照抄原文；引号里只能放原文原句，转述不要加引号。"
                    + "若 issues 提到事实强度闸或只能/只要/唯一/全部等词，删掉该词或改弱为 evidence_card.claim 允许的表述。");
                issues.add(bodyGap(draft, effectiveFormat));
                JsonNode proposed = call(repairSystem, JSON.writeValueAsString(
                    repairPayload(planned.modelSource(), planned.plan(), draft, issues)), budget);
                if (e instanceof DraftParagraphException paragraphErrors && draft instanceof ObjectNode original) {
                    ObjectNode candidate = original.deepCopy();
                    var parts = proposed.path("paragraphs");
                    for (int paragraph : paragraphErrors.issues().keySet()) {
                        JsonNode part = parts.path(paragraph - 1);
                        int expected = original.path("paragraphs").get(paragraph - 1).path("card").asInt(0);
                        if (part.path("card").asInt(0) != expected || repairText(part.path("text")).isBlank()) {
                            throw denied(e.getCode(), e.getMessage() + "；第 " + paragraph + " 段未保留原证据卡绑定");
                        }
                        ((ObjectNode) candidate.path("paragraphs").get(paragraph - 1)).put("text", part.path("text").asString());
                    }
                    draft = candidate;
                } else {
                    draft = proposed;
                }
                dump("draft-shape-" + round, draft);
            }
        }
    }

    private static String defaultCaption(JsonNode plan, int card) {
        for (var intent : plan.path("image_intents")) {
            if (intent.path("section").asInt(0) != card) continue;
            String caption = intent.path("caption_hint").asString("").strip()
                .replaceFirst("^资料图[：:]\\s*", "");
            if (!caption.isBlank()) return caption.length() > 40 ? caption.substring(0, 40) : caption;
        }
        return "现场示意图";
    }

    private static String cleanText(String value) {
        return ArticleQualityGate.normalize(value).replaceAll("\\s+([。！？；，、：])", "$1");
    }

    String source(NewsArticleBody evidence, String bodySelector) {
        String source;
        try {
            source = Jsoup.parse(evidence.html()).select(bodySelector).text().strip();
        } catch (IllegalArgumentException e) {
            throw denied("article_auto_source_selector", "正文取证闸：来源正文选择器无效");
        }
        if (source.length() < ArticleResearchBodyFetcher.MIN_READABLE_CHARS) throw denied("article_auto_source_short", "正文取证闸：原页缺乏可用正文，不能按热榜摘要写作");
        // 证据链必须使用完整正文；模型输入窗口另行裁剪，不能拿裁剪后的文本当唯一事实源。
        return source;
    }

    /** 新闻研究包适配回旧正文契约：正文、链接、抓取时间与原文哈希随包保留。 */
    private NewsArticleBody toLegacyBody(ArticleResearchPackage pkg) {
        String htmlSha256 = pkg.evidence().stream()
            .filter(item -> "url".equals(item.kind()))
            .map(EvidenceItem::body)
            .filter(value -> value != null && !value.isBlank())
            .findFirst()
            .orElseGet(() -> DigestUtil.sha256Hex(pkg.bodyHtml()));
        return new NewsArticleBody(pkg.ref().url(), pkg.fetchedAt(), pkg.bodyHtml(), htmlSha256);
    }

    /** 模型上下文窗口策略；只影响提示词，不影响 Claim 和审计用的完整正文。 */
    String sourceForModel(String source) {
        int max = v2Policy == null ? 14000 : Math.max(4000, v2Policy.getMaxModelSourceChars());
        return source.length() <= max ? source : source.substring(0, max);
    }

    /** 账号文风只约束表达方式；不得引入原文没有的事实、经历或身份。 */
    private String voiceAware(String system, String account) {
        if (voiceProfiles == null || account == null || account.isBlank()) return system;
        try {
            String voice = voiceProfiles.promptFor(account);
            if (voice == null || voice.isBlank()) return system;
            return system + "\n\n---\n\n## 账号文风（只改表达，不新增事实）\n\n" + voice;
        } catch (RuntimeException e) {
            log.warn("图文文风读取失败，沿用默认提示词 account={} reason={}", account, e.getClass().getSimpleName());
            return system;
        }
    }

    /** 解析本次 Run 冻结的账号画像；服务缺失、账号为空或读取异常时返回 null，行为退回旧链路。 */
    private AccountProfileSnapshot resolveFrozenProfile(String account) {
        if (accountProfiles == null || account == null || account.isBlank()) return null;
        try {
            return accountProfiles.resolveActive(account);
        } catch (RuntimeException e) {
            log.warn("账号画像读取失败，沿用默认提示词 account={} reason={}", account, e.getClass().getSimpleName());
            return null;
        }
    }

    /** 策划阶段输入携带读者、栏目、平台约束；画像缺项时不写对应键。 */
    private String planInput(String title, String modelSource, String researchBrief,
                             AccountProfileSnapshot profile, ArticleFormatProfile format) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("topic", title);
        input.put("body", modelSource);
        if (researchBrief != null && !researchBrief.isBlank()) {
            input.put("research_brief", researchBrief);
        }
        if (profile != null) {
            if (StringUtils.isNotBlank(profile.audience())) input.put("audience", profile.audience());
            if (!profile.platforms().isEmpty()) input.put("platforms", List.copyOf(profile.platforms()));
            if (!profile.topics().isEmpty()) input.put("topics", List.copyOf(profile.topics()));
        }
        if (format != null && !format.isDefault()) {
            Map<String, Object> shape = new LinkedHashMap<>();
            shape.put("id", format.id());
            shape.put("narrative", format.narrative());
            shape.put("skeletons", format.skeletons());
            shape.put("cards", format.minCards() + "-" + format.maxCards());
            shape.put("paragraphs", format.minParagraphs() + "-" + format.maxParagraphs());
            shape.put("body_chars", format.minBody() + "-" + format.maxBody());
            input.put("format", shape);
        }
        return JSON.writeValueAsString(input);
    }

    /** 把冻结快照拼成提示词约束块；红线只作为禁止项，不作为事实或经历来源。 */
    private String profileAware(String system, AccountProfileSnapshot profile) {
        StringBuilder block = new StringBuilder("\n\n---\n\n## 账号画像（冻结版本 ")
            .append(profile.version()).append("；只约束表达与边界，不新增事实、经历或身份）");
        if (StringUtils.isNotBlank(profile.audience())) block.append("\n- 读者：").append(profile.audience());
        if (!profile.platforms().isEmpty()) block.append("\n- 目标平台：").append(String.join("、", profile.platforms()));
        if (!profile.topics().isEmpty()) block.append("\n- 栏目方向：").append(String.join("、", profile.topics()));
        if (StringUtils.isNotBlank(profile.voice())) block.append("\n- 表达文风：").append(profile.voice());
        if (!profile.redLines().isEmpty()) {
            block.append("\n- 红线（禁止项，不得违反；不得引入原文没有的事实、经历或身份）：");
            profile.redLines().forEach(red -> block.append("\n  - ").append(red));
        }
        return system + block;
    }

    /** 把冻结版本与哈希写进计划节点；后续画像改版不回改已冻结计划。 */
    private void freezeProfileIntoPlan(JsonNode plan, AccountProfileSnapshot profile) {
        if (profile == null || !(plan instanceof ObjectNode node)) return;
        node.put("account_profile_version", profile.version());
        node.put("account_profile_hash", profile.contentHash());
        if (StringUtils.isNotBlank(profile.audience())) node.put("audience", profile.audience());
        if (!profile.platforms().isEmpty()) {
            ArrayNode platforms = node.putArray("platforms");
            profile.platforms().forEach(platforms::add);
        }
        if (!profile.topics().isEmpty()) {
            ArrayNode topics = node.putArray("topics");
            profile.topics().forEach(topics::add);
        }
    }

    /**
     * 非默认格式才追加结构块；默认档案沿用资源里的结构规则。
     *
     * <p>格式约束高于画像的结构偏好和资源里的默认结构，但不能放宽事实与证据边界。
     */
    private String formatAware(String system, ArticleFormatProfile format) {
        if (format == null || format.isDefault()) return system;
        return system + "\n\n---\n\n## 本次文章格式（冻结档案 " + format.id()
            + "；优先于画像的结构偏好和默认结构，不放宽事实与证据边界）\n- 叙事：" + format.narrative()
            + "\n- 允许的结构骨架：" + String.join("、", format.skeletons())
            + "\n- 证据卡：" + format.minCards() + "-" + format.maxCards() + " 张（每卡展开一到三段短段）"
            + "\n- 段落：" + format.minParagraphs() + "-" + format.maxParagraphs() + " 段"
            + "\n- 正文：" + format.minBody() + "-" + format.maxBody() + " 字"
            + "\n- 标题 18-30 字、首段不超过 " + LEAD_MAX + " 字、其余每段 " + MIN_PARAGRAPH + "-" + MAX_PARAGRAPH
            + " 字、" + MIN_IMAGE_PARAGRAPHS + "-" + MAX_IMAGE_PARAGRAPHS + " 个 image_query 保持不变。";
    }

    /** 把冻结格式写进计划节点；后续改档案不回改已冻结计划。 */
    private void freezeFormatIntoPlan(JsonNode plan, ArticleFormatProfile format) {
        if (format == null || !(plan instanceof ObjectNode node)) return;
        node.put("format_profile_id", format.id());
        node.put("format_profile_version", format.version());
        node.put("format_profile_hash", format.contentHash());
    }

    /**
     * 审稿系统提示词 = 公共事实/配图契约 + 冻结格式自己的编辑 rubric。
     *
     * <p>不同格式的叙事承诺不同，评分只能按本格式的承诺判；事实与证据边界仍全局统一。
     */
    static String reviewSystem(ArticleFormatProfile format) {
        ArticleFormatProfile effective = format == null ? ArticleFormatProfile.standard() : format;
        String rubric = REVIEW_RUBRICS.get(effective.id());
        if (rubric == null) throw new IllegalStateException("缺少审稿 rubric：" + effective.id());
        return REVIEW_CORE.replace("<!-- EDITORIAL-RUBRIC -->", rubric.strip());
    }

    /** 局部修订复审：公共契约 + 本格式 rubric + 局部修订输出要求。 */
    static String localReviewSystem(ArticleFormatProfile format) {
        return reviewSystem(format) + "\n\n---\n\n" + LOCAL_REVIEW_ADDENDUM;
    }

    private static Map<String, String> rubrics() {
        Map<String, String> map = new LinkedHashMap<>();
        for (String id : ArticleFormatProfile.ids()) {
            map.put(id, resource("/prompt/toutiao-article/rubrics/" + id + ".md"));
        }
        return Map.copyOf(map);
    }

    /** 结构修复的硬规则文本；默认档案与历史提示词一致。 */
    private static String shapeRule(ArticleFormatProfile format) {
        return "标题18-30字；证据卡" + format.minCards() + "-" + format.maxCards() + "张、每卡展开一到三段；正文"
            + format.minParagraphs() + "-" + format.maxParagraphs()
            + "段、合计" + format.minBody() + "-" + format.maxBody() + "字；每段"
            + MIN_PARAGRAPH + "-" + MAX_PARAGRAPH + "字；首段不超过" + LEAD_MAX
            + "字；" + MIN_IMAGE_PARAGRAPHS + "-" + MAX_IMAGE_PARAGRAPHS + "个image_query；";
    }

    /** 只报实测篇幅和冻结范围的差额，避免向超长段发出不能缩短的指令。 */
    private static String bodyGap(JsonNode draft, ArticleFormatProfile format) {
        int body = 0;
        for (JsonNode part : draft.path("paragraphs")) {
            body += ArticleQualityGate.codePoints(part.path("text").asString("").strip());
        }
        String measured = "正文实测 " + body + " 字，";
        if (body < format.minBody()) {
            return measured + "低于下限 " + (format.minBody() - body) + " 字。";
        }
        if (body > format.maxBody()) {
            return measured + "超出上限 " + (body - format.maxBody()) + " 字。";
        }
        return measured + "已在 " + format.minBody() + "–" + format.maxBody() + " 字区间。";
    }

    private ArticleClaimGate.Options v2Options(ArticleFormatProfile format) {
        ArticleFormatProfile effective = format == null ? ArticleFormatProfile.standard() : format;
        if (v2Policy == null) {
            return new ArticleClaimGate.Options(effective.minBody(), effective.maxBody(), 18, 30, 350,
                effective.minParagraphs(), effective.maxParagraphs());
        }
        if (effective.isDefault()) {
            return new ArticleClaimGate.Options(v2Policy.getMinBodyChars(), v2Policy.getMaxBodyChars(),
                v2Policy.getMinTitleChars(), v2Policy.getMaxTitleChars(), v2Policy.getMinSourceChars(),
                effective.minParagraphs(), effective.maxParagraphs());
        }
        // 格式档案决定编辑契约；标题与来源下限仍沿用部署配置。
        return new ArticleClaimGate.Options(effective.minBody(), effective.maxBody(),
            v2Policy.getMinTitleChars(), v2Policy.getMaxTitleChars(), v2Policy.getMinSourceChars(),
            effective.minParagraphs(), effective.maxParagraphs());
    }

    /**
     * 标题候选确定性打分并按分数排序：只排序并写入 score，不改写候选文本，契约仍是“从候选中选”。
     * 分数进质量报告，便于之后对照点击表现调整权重。
     */
    static void rankTitleCandidates(JsonNode plan, String source) {
        var titles = plan.path("title_candidates");
        if (!titles.isArray() || titles.size() < 2 || !(plan instanceof ObjectNode object)) return;
        record Scored(int index, int score, JsonNode node) { }
        var scored = new ArrayList<Scored>();
        for (int i = 0; i < titles.size(); i++) {
            var item = titles.get(i);
            int score = titleScore(item.path("text").asString(""), item.path("formula").asString(""),
                item.path("evidence_quote").asString(""), source);
            if (item instanceof ObjectNode node) node.put("score", score);
            scored.add(new Scored(i, score, item));
        }
        scored.sort(java.util.Comparator.comparingInt(Scored::score).reversed()
            .thenComparingInt(Scored::index));
        var sorted = JSON.createArrayNode();
        scored.forEach(item -> sorted.add(item.node()));
        object.set("title_candidates", sorted);
    }

    /** 满分 100：引文可定位 20、长度 30、前 16 字有主体或数字 25、公式信号 25。引文不可定位直接 0 分。 */
    static int titleScore(String text, String formula, String evidenceQuote, String source) {
        String value = text == null ? "" : text.strip();
        if (!ArticleQualityGate.containsQuote(source, evidenceQuote)) return 0;
        int length = ArticleQualityGate.codePoints(value);
        int score = length >= 20 && length <= 26 ? 30 : length >= 18 && length <= 30 ? 18 : 0;
        String head = value.length() > 16 ? value.substring(0, value.offsetByCodePoints(0, 16)) : value;
        if (head.matches(".*\\d.*") || head.matches(".*[A-Za-z]{2,}.*")) score += 25;
        score += 20;
        score += switch (formula == null ? "" : formula) {
            case "数字清单" -> value.matches(".*\\d.*") ? 25 : 0;
            case "疑问悬念" -> value.contains("？") || value.contains("?") || value.endsWith("吗") ? 25 : 0;
            case "反转结论", "对比站队", "判断分析" ->
                value.contains("却") || value.contains("但") || value.contains("并非") || value.contains("不是") ? 25 : 0;
            case "实用指南" -> value.contains("先") || value.contains("怎么") || value.contains("如何") ? 25 : 0;
            case "情绪共鸣" -> 10;
            default -> 0;
        };
        return Math.min(100, score);
    }

    private void validatePlan(JsonNode plan, String source, ArticleFormatProfile format) {
        ArticleFormatProfile effective = format == null ? ArticleFormatProfile.standard() : format;
        if ("reject".equals(plan.path("category").asString(""))) {
            throw denied("article_auto_topic", "选题闸：题材不适合自动图文白名单");
        }
        if (!TOPICS.contains(plan.path("category").asString(""))) {
            throw denied("article_auto_topic", "选题闸：题材不在自动白名单");
        }
        int potential = plan.path("viral_potential").asInt(0);
        if (potential < 7) {
            throw denied("article_auto_topic", "选题闸：爆款潜力不足（" + potential + "/10），不值得占用发布位");
        }
        String skeleton = plan.path("skeleton").asString("");
        if (!SKELETONS.contains(skeleton) || !effective.skeletons().contains(skeleton)) {
            throw denied("article_auto_plan", "策划闸：结构骨架不在格式「" + effective.id() + "」白名单："
                + skeleton + "；允许 " + String.join("/", effective.skeletons()));
        }
        String hook = ArticleQualityGate.normalize(plan.path("hook_fact").asString(""));
        if (hook.length() < 8 || hook.length() > 80 || !ArticleQualityGate.containsQuote(source, hook)) {
            throw denied("article_auto_plan", "策划闸：开场事实无法在原文中逐字定位（长度 " + hook.length() + "）");
        }
        for (String field : List.of("reader", "promise", "angle", "stakes", "counter")) {
            String value = plan.path(field).asString("").strip();
            if (value.isEmpty() || value.length() > 100) {
                throw denied("article_auto_plan", "策划闸：" + field + " 缺失或过长（当前 " + value.length() + " 字，要求 1-100）");
            }
        }
        String ending = ArticleQualityGate.normalize(plan.path("ending_question").asString("")).replace('?', '？');
        if (ending.length() < 6 || ending.length() > 60 || !ending.contains("？") || ending.contains("怎么看")) {
            throw denied("article_auto_plan", "策划闸：结尾互动问题必须是读者能凭经验回答的具体问句");
        }
        var outline = plan.path("outline");
        if (!outline.isArray() || outline.size() < effective.minCards()
            || outline.size() > effective.maxCards()) {
            throw denied("article_auto_plan", "策划闸：证据卡/结构推进点应为 " + effective.minCards()
                + "-" + effective.maxCards() + " 条（格式 " + effective.id() + "；每卡展开一到三段短段）");
        }
        validatePlanQuotes(plan, source);
        validateEvidenceCards(plan, outline.size(), source);
        var titles = plan.path("title_candidates");
        if (!titles.isArray() || titles.size() < 6 || titles.size() > 8) {
            throw denied("article_auto_plan", "策划闸：标题候选应为 6-8 条");
        }
        Set<String> seenTitles = new HashSet<>();
        Set<String> seenFormulas = new HashSet<>();
        for (int i = 0; i < titles.size(); i++) {
            var item = titles.get(i);
            String text = item.path("text").asString("").strip();
            int length = ArticleQualityGate.codePoints(text);
            String formula = item.path("formula").asString("");
            String quote = ArticleQualityGate.normalize(item.path("evidence_quote").asString(""));
            boolean support = ArticleQualityGate.supportsQuote(source, quote);
            // 一次只报一条原因：修复模型要靠这句话定位改哪里，笼统的“不合格”只会让它换标题重掷。
            String reason = null;
            if (length < 18 || length > 30) reason = "长度 " + length + " 字，应为 18-30 字";
            else if (!TITLE_FORMULAS.contains(formula)) reason = "公式「" + formula + "」不在允许列表";
            else if (!seenTitles.add(text)) reason = "标题与前面的候选重复";
            else if (quote.length() < 12 || quote.length() > 240) reason = "evidence_quote 长度 " + quote.length() + "，应为 12-240";
            else if (!support) reason = "evidence_quote 无法在原文逐字定位";
            if (reason != null) {
                throw denied("article_auto_plan", "策划闸：标题候选第 " + (i + 1) + " 条不合格：" + reason);
            }
            seenFormulas.add(formula);
        }
        if (seenFormulas.size() < 3) throw denied("article_auto_plan", "策划闸：标题公式过于单一");
        var intents = plan.path("image_intents");
        if (intents.isArray()) {
            if (intents.size() < MIN_IMAGE_PARAGRAPHS || intents.size() > MAX_IMAGE_PARAGRAPHS) {
                throw denied("article_auto_plan", "策划闸：配图意图应为 " + MIN_IMAGE_PARAGRAPHS
                    + "-" + MAX_IMAGE_PARAGRAPHS + " 条");
            }
            for (var intent : intents) {
                int section = intent.path("section").asInt(0);
                String query = intent.path("query").asString("").strip().toLowerCase();
                if (section < 1 || section > outline.size() || !IMAGE_QUERY.matcher(query).matches()) {
                    throw denied("article_auto_plan", "策划闸：配图意图的卡号或英文检索词不合规");
                }
            }
        }
        if (plan.has("cover_brief")) validateCoverBrief(plan.path("cover_brief"));
    }

    /** 封面意图是新契约；模型漏写时用 promise 与首条配图意图补一个可执行版本，不阻断整篇。 */
    private static void freezeCoverBrief(JsonNode plan) {
        if (plan.has("cover_brief")) return;
        String promise = plan.path("promise").asString("").strip();
        String visual = "";
        var intents = plan.path("image_intents");
        if (intents.isArray() && !intents.isEmpty()) visual = intents.get(0).path("query").asString("").strip();
        ((ObjectNode) plan).putObject("cover_brief")
            .put("promise", promise.length() >= 8 ? promise : "读者能从这篇报道得到的具体判断")
            .put("visual", visual.isBlank() ? "news event" : visual)
            .put("avoid", "不暗示现场和当事人");
    }

    private static void validateCoverBrief(JsonNode brief) {
        String promise = brief.path("promise").asString("").strip();
        String visual = brief.path("visual").asString("").strip().toLowerCase();
        String avoid = brief.path("avoid").asString("").strip();
        if (!brief.isObject() || promise.length() < 8 || promise.length() > 60
            || avoid.length() < 8 || avoid.length() > 60 || !IMAGE_QUERY.matcher(visual).matches()
            || visual.split("\\s+").length < 2 || visual.split("\\s+").length > 5) {
            throw denied("article_auto_plan", "策划闸：cover_brief 的 promise/visual/avoid 不合规");
        }
    }

    /**
     * 策划案的引号会被写稿沿用：自由文本里出现非原文引语时先在策划闸退掉，
     * 交给定向修复去掉引号，避免写稿照抄后到成稿引语闸才失败。
     */
    private static void validatePlanQuotes(JsonNode plan, String source) {
        for (String field : List.of("reader", "promise", "angle", "stakes", "counter", "ending_question")) {
            checkPlanQuote(plan.path(field).asString(""), field, source);
        }
        var outline = plan.path("outline");
        for (int i = 0; i < outline.size(); i++) {
            checkPlanQuote(outline.get(i).asString(""), "outline 第 " + (i + 1) + " 条", source);
        }
    }

    private static void checkPlanQuote(String text, String what, String source) {
        var matcher = QUOTED.matcher(ArticleQualityGate.normalize(text));
        while (matcher.find()) {
            String phrase = matcher.group(1).strip();
            if (!ArticleQualityGate.containsQuote(source, phrase)) {
                throw denied("article_auto_plan", "策划闸：" + what + " 的「" + phrase
                    + "」不是原文逐字原句；转述不要加引号");
            }
        }
    }

    /**
     * 证据卡是策划与写稿之间的事实契约：一段一卡、引文逐字可定位、claim 不得比引文更强。
     * 对齐 STORM 的“先证据后写作”和 SAFE/FActScore 的原子事实核验，避免初稿先写完再反复退稿。
     */
    private static void validateEvidenceCards(JsonNode plan, int outlineSize, String source) {
        var cards = plan.path("evidence_cards");
        if (!cards.isArray() || cards.size() != outlineSize) {
            throw denied("article_auto_plan",
                "策划闸：evidence_cards 必须与 outline 一一对应（" + outlineSize + " 张）");
        }
        for (int i = 0; i < cards.size(); i++) {
            var card = cards.get(i);
            String claim = ArticleQualityGate.normalize(card.path("claim").asString(""));
            String quote = ArticleQualityGate.normalize(card.path("quote").asString(""));
            if (claim.length() < 8 || claim.length() > 80) {
                throw denied("article_auto_plan", "策划闸：第 " + (i + 1) + " 张证据卡 claim 应为 8-80 字");
            }
            if (quote.length() < 12 || quote.length() > 120 || !ArticleQualityGate.containsQuote(source, quote)) {
                throw denied("article_auto_plan",
                    "策划闸：第 " + (i + 1) + " 张证据卡 quote 必须从原文逐字连续摘录 12-120 字");
            }
            String stronger = strengthViolation(claim, quote);
            if (stronger != null) {
                throw denied("article_auto_plan",
                    "策划闸：第 " + (i + 1) + " 张证据卡 claim 用了原文没有的强度词「" + stronger + "」");
            }
        }
    }

    /** 返回 text 中第一个无法在 evidence 找到的绝对化强度词；没有则返回 null。 */
    private static String strengthViolation(String text, String evidence) {
        var matcher = CLAIM_STRENGTH.matcher(ArticleQualityGate.normalize(text));
        String normalizedEvidence = ArticleQualityGate.normalize(evidence);
        while (matcher.find()) {
            String token = matcher.group();
            if (!normalizedEvidence.contains(token)) return token;
        }
        return null;
    }

    private void rejectDraftShape(JsonNode draft, JsonNode plan, String source, ArticleFormatProfile format) {
        if ("reject".equals(draft.path("category").asString(""))) {
            throw denied("article_auto_topic", "选题闸：题材不适合自动图文白名单");
        }
        if (!TOPICS.contains(draft.path("category").asString(""))) {
            throw denied("article_auto_topic", "选题或写稿闸：题材不在自动白名单（" + draft.path("category").asString("") + "）");
        }
        String title = draft.path("title").asString("").strip();
        int titleLength = ArticleQualityGate.codePoints(title);
        if (titleLength < 18 || titleLength > 30) {
            throw denied("article_auto_contract", "成稿结构闸：标题应为 18-30 字，当前 " + titleLength + " 字");
        }
        String formula = draft.path("title_formula").asString("");
        if (!TITLE_FORMULAS.contains(formula)) throw denied("article_auto_contract", "成稿结构闸：标题公式不在白名单");
        var titleNumbers = NumericTokens.unsupported(title, source);
        if (!titleNumbers.isEmpty()) {
            throw denied("article_auto_contract", "成稿数字闸：标题的数字或日期「" + String.join("、", titleNumbers)
                + "」在原文中找不到依据；标题只能逐字照抄原文数字，不能取整或换算");
        }
        if (draft.has("hook_type") && !HOOK_TYPES.contains(draft.path("hook_type").asString(""))) {
            // 开场类型只是写作提示，没有下游消费；修复模型偶尔自造标签，记日志后忽略，不为一个标签报废整篇。
            log.warn("图文开场类型不在白名单，忽略该字段 hook_type={}", draft.path("hook_type").asString(""));
            if (draft instanceof ObjectNode node) node.remove("hook_type");
        }
        ArticleFormatProfile effective = format == null ? ArticleFormatProfile.standard() : format;
        var paragraphs = draft.path("paragraphs");
        if (!paragraphs.isArray() || paragraphs.size() < effective.minParagraphs()
            || paragraphs.size() > effective.maxParagraphs()) {
            throw denied("article_auto_contract", "成稿结构闸：段落数应为 " + effective.minParagraphs()
                + "–" + effective.maxParagraphs() + "（格式 " + effective.id() + "）");
        }
        var evidenceCards = plan.path("evidence_cards");
        int cards = evidenceCards.isArray() ? evidenceCards.size() : 0;
        if (cards > 0) {
            int previous = 0;
            for (int i = 0; i < paragraphs.size(); i++) {
                int card = paragraphs.get(i).path("card").asInt(0);
                // 一张卡可展开多段，但卡号必须落在冻结卡范围内且不倒退，否则后段会借到前段的事实。
                if (card < 1 || card > cards || card < previous) {
                    throw denied("article_auto_contract", "成稿证据闸：第 " + (i + 1) + " 段 card 应为 1-"
                        + cards + " 且不倒退，实际为 " + (card == 0 ? "空" : String.valueOf(card)));
                }
                previous = card;
            }
        }
        int imageQueries = 0;
        int bodyLength = 0;
        Map<Integer, List<String>> paragraphErrors = new LinkedHashMap<>();
        for (int i = 0; i < paragraphs.size(); i++) {
            String text = paragraphs.get(i).path("text").asString("").strip();
            bodyLength += ArticleQualityGate.codePoints(text);
            JsonNode card = cards == 0 ? evidenceCards : evidenceCards.path(cardIndex(paragraphs, i + 1) - 1);
            if (!card.isMissingNode() && !ArticleQualityGate.containsQuote(source, card.path("quote").asString(""))) {
                throw denied("article_auto_contract", "成稿证据闸：第 " + (i + 1) + " 段证据卡引文无法在原文定位");
            }
            List<String> textIssues = paragraphTextIssues(i + 1, text, card, source);
            if (!textIssues.isEmpty()) paragraphErrors.put(i + 1, textIssues);
            String query = imageQuery(paragraphs.get(i));
            if (query != null) {
                imageQueries++;
                if (!IMAGE_QUERY.matcher(query).matches()) {
                    throw denied("article_auto_image_query", "配图闸：第 " + (i + 1) + " 段的图库检索词不合规");
                }
                // 配图意图绑在证据卡上：同卡展开的多段用同一检索词，不能另起一套词。
                String plannedQuery = plannedImageQuery(plan, cardIndex(paragraphs, i + 1));
                if (plannedQuery != null && !plannedQuery.equals(query)) {
                    throw denied("article_auto_image_query", "配图闸：第 " + (i + 1)
                        + " 段必须使用所属证据卡冻结的视觉检索词「" + plannedQuery + "」，不能改成「" + query + "」");
                }
            }
        }
        if (!paragraphErrors.isEmpty()) throw new DraftParagraphException(paragraphErrors);
        if (bodyLength < effective.minBody() || bodyLength > effective.maxBody()) {
            throw denied("article_auto_contract", "成稿结构闸：正文 " + bodyLength + " 字，应为 "
                + effective.minBody() + "–" + effective.maxBody() + "（格式 " + effective.id() + "）");
        }
        if (imageQueries < MIN_IMAGE_PARAGRAPHS || imageQueries > MAX_IMAGE_PARAGRAPHS) {
            throw denied("article_auto_contract", "成稿结构闸：需要 " + MIN_IMAGE_PARAGRAPHS + "–" + MAX_IMAGE_PARAGRAPHS + " 段配图检索词");
        }
        // 互动结尾是爆款链路的明确要求：末段必须以策划阶段定下的读者问题收尾，缺了就定向修复。
        String ending = ArticleQualityGate.normalize(plan.path("ending_question").asString("")).replace('?', '？');
        String last = ArticleQualityGate.normalize(paragraphs.get(paragraphs.size() - 1).path("text").asString("")).replace('?', '？');
        if (ending.length() >= 6 && !ArticleQualityGate.containsQuote(last, ending)) {
            throw denied("article_auto_contract", "成稿结构闸：最后一段必须以编辑简报的 ending_question 原句收尾");
        }
    }

    /** 段内确定性闸：写稿、局部修订使用相同的长度、证据强度和数字边界。 */
    private static List<String> paragraphTextIssues(int paragraph, String text, JsonNode card, String source) {
        List<String> issues = new ArrayList<>();
        int length = ArticleQualityGate.codePoints(text);
        // 段落硬下限取 20 字：短段结构里一句话成段（尤其结尾问句）是常态，评分区间另由质量闸计。
        int max = paragraph == 1 ? LEAD_MAX : MAX_PARAGRAPH;
        if (length < MIN_PARAGRAPH || length > max) {
            issues.add("成稿结构闸：第 " + paragraph + " 段长度 " + length + " 字，应为 " + MIN_PARAGRAPH + "-" + max + " 字");
        }
        if (!card.isMissingNode()) {
            String quote = card.path("quote").asString("");
            String stronger = strengthViolation(text, card.path("claim").asString("") + " " + quote);
            if (stronger != null) {
                issues.add("成稿事实强度闸：第 " + paragraph + " 段使用「" + stronger + "」，超出本段证据卡的表述强度");
            }
            var unsupported = NumericTokens.unsupported(text, quote);
            if (!unsupported.isEmpty()) {
                issues.add("成稿数字闸：第 " + paragraph + " 段的数字「" + String.join("、", unsupported)
                    + "」在本段证据卡引文中找不到依据");
            }
        }
        if (source != null && !source.isBlank()) {
            var matcher = QUOTED.matcher(text);
            while (matcher.find()) {
                String phrase = matcher.group(1).strip();
                if (!ArticleQualityGate.containsQuote(source, phrase)) {
                    issues.add("成稿引语闸：第 " + paragraph + " 段的「" + phrase
                        + "」不是原文逐字原句；引号里只能放原文原话，转述要去掉引号");
                    break;
                }
            }
        }
        return issues;
    }

    private static final class DraftParagraphException extends HeronBusinessException {
        @java.io.Serial
        private static final long serialVersionUID = 1L;
        private final Map<Integer, List<String>> issues;

        private DraftParagraphException(Map<Integer, List<String>> issues) {
            super(409, "article_auto_contract", String.join("；", issues.values().stream().flatMap(List::stream).toList()));
            this.issues = issues;
        }

        private Map<Integer, List<String>> issues() {
            return issues;
        }
    }

    private Map<Integer, List<ArticleImageSources.Candidate>> buildOffers(JsonNode draft, String provider) {
        var providers = imageProviders(provider);
        var offers = new LinkedHashMap<Integer, List<ArticleImageSources.Candidate>>();
        var paragraphs = draft.path("paragraphs");
        for (int i = 0; i < paragraphs.size(); i++) {
            JsonNode part = paragraphs.get(i);
            String query = imageQuery(part);
            if (query == null) continue;
            int paragraph = i + 1;
            var queries = new ArrayList<String>();
            queries.add(query);
            queries.addAll(fallbackQueries(query));
            var found = new ArrayList<ArticleImageSources.Candidate>();
            HeronBusinessException upstreamFailure = null;
            for (String candidateQuery : queries) {
                if (found.size() >= MIN_OFFERS) break;
                for (int p = 0; p < providers.size(); p++) {
                    String candidateProvider = providers.get(p);
                    try {
                        // 不在 visual 阶段逐张下载：图源会按请求数限流（429）。
                        // 只把候选累积去重，下载与授权核验留到 audit 选图时按需进行。
                        var results = images.search(candidateProvider, candidateQuery);
                        boolean next = p + 1 < providers.size();
                        if (results.isEmpty()) {
                            if (next) log.info("图文图源回退 paragraph={} query={} from={} to={} reason=empty",
                                paragraph, candidateQuery, candidateProvider, providers.get(p + 1));
                            continue;
                        }
                        for (ArticleImageSources.Candidate candidate : results) {
                            boolean duplicate = found.stream().anyMatch(item ->
                                item.provider().equals(candidate.provider()) && item.id().equals(candidate.id()));
                            if (!duplicate) found.add(candidate);
                            if (found.size() >= OFFER_LIMIT) break;
                        }
                        break;
                    } catch (HeronBusinessException e) {
                        // 图源搜索偶发 504/连接失败时继续尝试下一图源；授权、参数等确定性错误直接上抛。
                        if (!"article_image_upstream".equals(e.getCode())) throw e;
                        upstreamFailure = e;
                        boolean next = p + 1 < providers.size();
                        log.warn("图文图源回退 paragraph={} query={} from={} to={} reason=upstream error={}",
                            paragraph, candidateQuery, candidateProvider, next ? providers.get(p + 1) : "<none>",
                            e.getMessage());
                    }
                }
                if (found.size() < MIN_OFFERS) {
                    log.info("图文配图候选不足，继续兜底 paragraph={} query={} candidates={}",
                        paragraph, candidateQuery, found.size());
                }
            }
            if (found.isEmpty()) {
                if (upstreamFailure != null) throw upstreamFailure;
                throw denied("article_auto_image_missing", "配图闸：第 " + paragraph + " 段的图库检索词「" + query
                    + "」没有候选图，换成更通用、可拍摄的英文具体名词（如 charging station、smartphone、office），不要品牌名和抽象词");
            }
            var relevant = relevantCandidates(part.path("text").asString(""), found);
            if (relevant.isEmpty()) {
                log.info("图文配图无实体相关候选，保留通用示意图 paragraph={} query={} candidates={}",
                    paragraph, query, found.size());
            } else if (relevant.size() < found.size()) {
                log.info("图文配图剔除无关候选 paragraph={} kept={} dropped={}",
                    paragraph, relevant.size(), found.size() - relevant.size());
                found = new ArrayList<>(relevant);
            }
            offers.put(paragraph, found.stream().limit(OFFER_LIMIT).toList());
        }
        return offers;
    }

    /** 解析 provider 链；单值仍按只有一项的链处理，未知项直接拒绝。 */
    static List<String> imageProviders(String provider) {
        var chain = new LinkedHashSet<String>();
        for (String item : (provider == null ? "" : provider).split(",")) {
            String value = item.strip().toLowerCase(Locale.ROOT);
            if (value.isEmpty()) continue;
            if (!Set.of("openverse", "pexels", "pixabay").contains(value)) {
                throw new HeronBusinessException(400, "article_image_input", "图源链只支持 openverse、pexels 或 pixabay");
            }
            chain.add(value);
        }
        if (chain.isEmpty()) throw new HeronBusinessException(400, "article_image_input", "图源链不能为空");
        return List.copyOf(chain);
    }

    /** 实体词：含字母的英文专名、型号与带单位的数字（如 RTX、Spark、M016EB、100W）。纯数字不算实体。 */
    private static final Pattern ENTITY = Pattern.compile("[A-Za-z0-9][A-Za-z0-9.\\-]{2,}");
    /** 图库标题里高频的通用词，命中它们不代表候选图讲的是这一段的主体。 */
    private static final Set<String> ENTITY_STOPWORDS = Set.of(
        "file", "jpg", "jpeg", "png", "the", "and", "for", "with", "from", "top", "open", "photo", "image",
        "picture", "view", "zoom", "zoomed", "installed", "new", "old");

    /**
     * 候选图标题必须提到本段的实体词才算相关；一个都不沾的候选容易变成“同类但不是这个产品”的图。
     * 段落没有实体词、或没有任何候选命中时返回空列表，由调用方保留全部候选。
     */
    static List<ArticleImageSources.Candidate> relevantCandidates(String paragraphText,
                                                                   List<ArticleImageSources.Candidate> candidates) {
        var tokens = new LinkedHashSet<String>();
        var matcher = ENTITY.matcher(paragraphText == null ? "" : paragraphText);
        while (matcher.find()) {
            String token = matcher.group().toLowerCase(java.util.Locale.ROOT);
            if (token.chars().anyMatch(Character::isLetter) && !ENTITY_STOPWORDS.contains(token)) tokens.add(token);
        }
        if (tokens.isEmpty()) return List.of();
        var relevant = new ArrayList<ArticleImageSources.Candidate>();
        for (ArticleImageSources.Candidate candidate : candidates) {
            String title = candidate.title() == null ? "" : candidate.title().toLowerCase(java.util.Locale.ROOT);
            if (tokens.stream().anyMatch(title::contains)) relevant.add(candidate);
        }
        return relevant;
    }

    private static String imageQuery(JsonNode paragraph) {
        JsonNode node = paragraph.path("image_query");
        if (!node.isTextual()) return null;
        String query = node.asString("").strip().toLowerCase();
        return query.isEmpty() ? null : query;
    }

    /** 策划阶段冻结的视觉意图：同一段落一旦有 query，写稿只能用这一词，避免计划与成稿各搜一套图。 */
    private static String plannedImageQuery(JsonNode plan, int section) {
        JsonNode intents = plan.path("image_intents");
        if (!intents.isArray()) return null;
        for (JsonNode intent : intents) {
            if (intent.path("section").asInt(0) == section) {
                String query = intent.path("query").asString("").strip().toLowerCase();
                return query.isEmpty() ? null : query;
            }
        }
        return null;
    }

    /** 先按题材兜底，再逐级缩短检索词，最后才退到泛词；每级只在前一级为空时才调用图库。 */
    private static List<String> fallbackQueries(String query) {
        var out = new java.util.LinkedHashSet<String>();
        String value = query.toLowerCase();
        if (value.contains("tesla") || value.contains("charging") || value.contains("charger") || value.contains("electric car")) out.add("electric car charging");
        if (value.matches(".*\\bai\\b.*") || value.contains("artificial") || value.contains("robot")) out.add("artificial intelligence");
        if (value.contains("phone") || value.contains("iphone") || value.contains("app") || value.contains("smartphone")) out.add("smartphone");
        if (value.contains("certification") || value.contains("document") || value.contains("certificate")) {
            out.add("office document");
            out.add("smartphone");
        }
        if (value.contains("game") || value.contains("gaming")) out.add("video game");
        if (value.contains("home") || value.contains("appliance")) out.add("home appliance");
        if (value.contains("health") || value.contains("medical")) out.add("health");
        if (value.contains("office") || value.contains("work")) out.add("office");
        String[] words = value.trim().split("\\s+");
        if (words.length >= 3) out.add(words[words.length - 2] + " " + words[words.length - 1]);
        if (words.length >= 2) out.add(words[0]);
        if (value.contains("car") || value.contains("vehicle")) out.add("car");
        out.add("technology");
        return List.copyOf(out);
    }

    private static List<Map<String, String>> offersPayload(Map<Integer, List<ArticleImageSources.Candidate>> offers) {
        var payload = new ArrayList<Map<String, String>>();
        offers.forEach((paragraph, list) -> {
            for (int i = 0; i < list.size(); i++) {
                var item = list.get(i);
                payload.add(Map.of(
                    "paragraph", Integer.toString(paragraph),
                    "option", Integer.toString(i + 1),
                    "title", item.title(),
                    "provider", item.provider(),
                    "id", item.id()));
            }
        });
        return payload;
    }

    private DraftResult materialize(JsonNode draft, JsonNode plan, JsonNode review, String source,
                                    Map<Integer, List<ArticleImageSources.Candidate>> offers, String provider) {
        if (!review.path("pass").isBoolean()) {
            log.warn("图文审核返回缺少 pass 字段 review={}", review);
            throw denied("article_auto_review_rejected", "内容审核闸：模型返回无法解析");
        }
        if (!review.path("pass").asBoolean()) {
            log.warn("图文事实审核未通过 review={}", review);
            String part = label(review.path("part").asString("content"));
            String reason = review.path("reason").asString("rejected");
            throw denied("article_auto_review_rejected", "内容审核闸：" + part + "未通过（" + reason + "）");
        }
        String titleQuote = review.path("title_quote").asString("").strip();
        if (titleQuote.length() < 20 || titleQuote.length() > 240 || !ArticleQualityGate.supportsQuote(source, titleQuote)) {
            throw denied("article_auto_review_rejected", "内容审核闸：标题证据无法在原文中定位");
        }
        var quotes = review.path("paragraph_quotes");
        var paragraphs = draft.path("paragraphs");
        int cardCount = plan.path("evidence_cards").isArray() ? plan.path("evidence_cards").size() : 0;
        // 短段结构下多段共用一张卡：审稿可以逐段给引文，也可以逐卡给引文，但数量必须对得上其中一种。
        boolean perParagraph = quotes.isArray() && quotes.size() == paragraphs.size();
        boolean perCard = quotes.isArray() && cardCount > 0 && quotes.size() == cardCount;
        if (!perParagraph && !perCard) {
            throw denied("article_auto_review_rejected", "内容审核闸：段落证据数量不匹配");
        }
        for (int i = 0; i < paragraphs.size(); i++) {
            String quote = quotes.get(perParagraph ? i : cardIndex(paragraphs, i + 1) - 1).asString("").strip();
            String text = paragraphs.get(i).path("text").asString("");
            // 下限与审稿提示词一致（12 字）；更短的引文不足以支撑一段事实，更长的引文通常是拼接。
            if (quote.length() < 12 || quote.length() > 240 || !ArticleQualityGate.supportsQuote(source, quote)) {
                throw denied("article_auto_review_rejected", "内容审核闸：第 " + (i + 1) + " 段证据无法在原文中定位");
            }
            String evidenceQuote = cardQuote(plan, cardIndex(paragraphs, i + 1));
            if (evidenceQuote.isBlank()) evidenceQuote = quote;
            var unsupported = NumericTokens.unsupported(text, evidenceQuote);
            if (!unsupported.isEmpty()) {
                throw new NumberGateException("内容审核闸：第 " + (i + 1) + " 段数字或日期缺少原文支持「"
                    + String.join("、", unsupported) + "」", i + 1, evidenceQuote);
            }
        }
        int coverParagraph = review.path("cover_paragraph").asInt(0);
        var picks = new LinkedHashMap<String, ArticleBundleService.Selection>();
        var captions = new LinkedHashMap<Integer, String>();
        var rights = new LinkedHashMap<Integer, String>();
        var used = new HashSet<String>();
        var usedHashes = new ArrayList<Long>();
        for (var chosen : review.path("images")) {
            int paragraph = chosen.path("paragraph").asInt(0);
            int option = chosen.path("option").asInt(0);
            String caption = chosen.path("caption").asString("").strip().replaceFirst("^资料图[：:]\\s*", "");
            var slot = offers.get(paragraph);
            if (slot == null || option < 1 || option > slot.size() || caption.isEmpty() || caption.length() > 100) {
                throw denied("article_auto_image_review", "配图闸：第 " + paragraph + " 段选图或图注不合规");
            }
            Pick pick = usablePick(slot, option, used, usedHashes, paragraph);
            picks.put(Integer.toString(paragraph), pick.selection());
            captions.put(paragraph, caption);
            rights.put(paragraph, pick.rightsStatus());
        }
        if (picks.size() < MIN_IMAGE_PARAGRAPHS || picks.size() > MAX_IMAGE_PARAGRAPHS
            || !picks.containsKey(Integer.toString(coverParagraph))) {
            // 图片数量/封面是编排契约，不是事实判断；审核模型漏选时用候选图做确定性补齐，避免整篇因配图元数据退稿。
            if (!picks.containsKey(Integer.toString(coverParagraph)) && !picks.isEmpty()) {
                coverParagraph = Integer.parseInt(picks.keySet().iterator().next());
            }
            for (var entry : offers.entrySet()) {
                if (picks.size() >= MIN_IMAGE_PARAGRAPHS) break;
                int paragraph = entry.getKey();
                if (captions.containsKey(paragraph) || entry.getValue().isEmpty()) continue;
                try {
                    Pick pick = usablePick(entry.getValue(), 1, used, usedHashes, paragraph);
                    picks.put(Integer.toString(paragraph), pick.selection());
                    captions.put(paragraph, defaultCaption(plan, cardIndex(paragraphs, paragraph)));
                    rights.put(paragraph, pick.rightsStatus());
                } catch (HeronBusinessException ignored) {
                    // 该候选不可用时继续尝试下一段，最终数量不足仍由下面的闸门拦截。
                }
            }
            if (picks.size() < MIN_IMAGE_PARAGRAPHS || picks.size() > MAX_IMAGE_PARAGRAPHS) {
                throw denied("article_auto_image_review", "配图闸：封面段或图片数量不符合契约");
            }
            if (!picks.containsKey(Integer.toString(coverParagraph))) {
                coverParagraph = Integer.parseInt(picks.keySet().iterator().next());
            }
        }
        var coverOffers = offers.get(coverParagraph);
        if (coverOffers == null || coverOffers.isEmpty()) {
            throw denied("article_auto_image_review", "配图闸：封面段没有可用候选图");
        }
        String coverAssetId = reserveCoverAssetId(picks.keySet());
        Pick coverPick = usablePick(coverOffers, 1, used, usedHashes, coverParagraph);
        picks.put(coverAssetId, coverPick.selection());
        var article = JSON.createObjectNode().put("title", cleanText(draft.path("title").asString("")))
            .put("cover_asset_id", coverAssetId)
            .put("cover_rights_status", coverPick.rightsStatus());
        var output = article.putArray("paragraphs");
        for (int i = 0; i < paragraphs.size(); i++) {
            int paragraph = i + 1;
            var node = output.addObject().put("text", cleanText(paragraphs.get(i).path("text").asString("")));
            if (captions.containsKey(paragraph)) {
                node.putObject("image").put("asset_id", Integer.toString(paragraph))
                    .put("caption", captions.get(paragraph))
                    .put("rights_status", rights.getOrDefault(paragraph, "UNKNOWN"));
            }
        }
        List<String> violations = ToutiaoArticleContract.violations(article);
        if (!violations.isEmpty()) {
            throw denied("article_auto_contract", "成稿结构闸：" + String.join("；", violations.stream().limit(5).toList()));
        }
        return new DraftResult(article, Map.copyOf(picks), titleQuote);
    }

    /** 正文 asset_id 固定为段号；封面单独占一个未使用的 ID，避免与正文槽位共用同一张图源。 */
    private static String reserveCoverAssetId(Set<String> bodyImageAssetIds) {
        for (int n = 1; n <= 20; n++) {
            String candidate = Integer.toString(n);
            if (!bodyImageAssetIds.contains(candidate)) {
                return candidate;
            }
        }
        throw new HeronBusinessException(409, "article_auto_image_review", "配图闸：没有可用的封面图片 ID");
    }

    /**
     * 模型按视觉选的图可能下载回来是坏文件，或与已选图只差一个裁切；同段顺延到下一张可读且不近似的候选，
     * 避免到组包阶段才被去重闸拒绝、整条自动线白跑。
     */
    private Pick usablePick(List<ArticleImageSources.Candidate> slot, int option,
                            Set<String> used, List<Long> usedHashes, int paragraph) {
        HeronBusinessException upstreamFailure = null;
        for (int i = option - 1; i < slot.size(); i++) {
            var candidate = slot.get(i);
            String key = candidate.provider() + ":" + candidate.id();
            if (used.contains(key)) continue;
            try {
                var image = loadWithRetry(candidate);
                String rights = image == null ? "UNKNOWN" : rightsStatus(image.license());
                if (image != null) {
                    long hash = ImageInspector.inspect(image.bytes()).differenceHash();
                    if (usedHashes.stream().anyMatch(seen -> Long.bitCount(seen ^ hash) <= 6)) {
                        log.info("图文候选图与已选图近似，顺延下一张 paragraph={} provider={} id={}", paragraph,
                            candidate.provider(), candidate.id());
                        continue;
                    }
                    usedHashes.add(hash);
                }
                used.add(key);
                return new Pick(new ArticleBundleService.Selection(candidate.provider(), candidate.id()), rights);
            } catch (HeronBusinessException e) {
                if ("article_image_upstream".equals(e.getCode())) upstreamFailure = e;
                log.warn("图文候选图不可用 paragraph={} provider={} id={} reason={}", paragraph,
                    candidate.provider(), candidate.id(), e.getMessage());
            }
        }
        if (upstreamFailure != null) {
            // 全部候选只因图源瞬断不可用时，保留可重试语义，不能伪装成“这一段没有可用的图”。
            throw upstreamFailure;
        }
        throw denied("article_auto_image_missing", "配图闸：第 " + paragraph + " 段候选图均无法读取或与已选图重复");
    }

    /** 图源瞬时失败再试一次；许可、身份等确定性拒绝不重试。 */
    private ArticleImageSources.VerifiedImage loadWithRetry(ArticleImageSources.Candidate candidate) {
        try {
            return images.load(candidate.provider(), candidate.id());
        } catch (HeronBusinessException e) {
            if (!"article_image_upstream".equals(e.getCode())) throw e;
            log.info("图源瞬时失败，重试一次 provider={} id={}", candidate.provider(), candidate.id());
            return images.load(candidate.provider(), candidate.id());
        }
    }

    /** 把图源许可收敛为发布链认识的授权状态；未知一律 UNKNOWN，由发布准入拒绝。 */
    private static String rightsStatus(String license) {
        String value = license == null ? "" : license.strip().toUpperCase(java.util.Locale.ROOT);
        return switch (value) {
            case "CC0", "PUBLIC_DOMAIN", "PUBLIC DOMAIN" -> "PUBLIC_DOMAIN";
            case "CC_BY", "CC_BY_SA", "CC-BY", "CC-BY-SA", "PEXELS", "PIXABAY", "LICENSED" -> "LICENSED";
            case "OWNED" -> "OWNED";
            case "AUTHORIZED" -> "AUTHORIZED";
            default -> "UNKNOWN";
        };
    }

    private static List<String> reviewIssues(JsonNode review) {
        List<String> issues = new ArrayList<>();
        String part = label(review.path("part").asString("content"));
        String reason = review.path("reason").asString("");
        if (!reason.isBlank()) issues.add("事实审核未通过（" + part + "）：" + reason);
        var findings = review.path("fact_findings");
        if (findings.isArray()) {
            for (var finding : findings) {
                int paragraph = finding.path("paragraph").asInt(0);
                String draft = finding.path("draft").asString("").strip();
                String source = finding.path("source").asString("").strip();
                String fix = finding.path("fix").asString("").strip();
                if (paragraph > 0 && !draft.isBlank()) {
                    String item = "第 " + paragraph + " 段事实强度问题：草稿「" + draft + "」";
                    if (!source.isBlank()) item += "；原文「" + source + "」";
                    if (!fix.isBlank()) item += "；改为「" + fix + "」";
                    issues.add(item.length() > 300 ? item.substring(0, 300) : item);
                }
                if (issues.size() >= 8) break;
            }
        }
        var fixes = review.path("quality").path("must_fix");
        if (fixes.isArray()) {
            for (var fix : fixes) {
                String value = fix.isString() ? fix.asString() : fix.toString();
                if (!value.isBlank()) issues.add(value.length() > 220 ? value.substring(0, 220) : value);
                if (issues.size() >= 8) break;
            }
        }
        String comment = review.path("quality").path("comment").asString("");
        if (!comment.isBlank()) issues.add("编辑总评：" + comment);
        return issues;
    }

    private static Map<String, Object> repairPayload(String source, JsonNode plan, JsonNode draft, List<String> issues) {
        return repairPayload(source, plan, draft, issues, null);
    }

    private static Map<String, Object> repairPayload(String source, JsonNode plan, JsonNode draft, List<String> issues,
                                                     JsonNode review) {
        var array = JSON.createArrayNode();
        issues.stream().filter(item -> item != null && !item.isBlank()).distinct().limit(12).forEach(array::add);
        var payload = new LinkedHashMap<String, Object>();
        payload.put("body", source);
        payload.put("brief", plan);
        payload.put("draft", draft);
        payload.put("issues", array);
        if (plan.path("evidence_cards").isArray()) {
            payload.put("evidence_cards", plan.path("evidence_cards"));
        }
        if (review != null) {
            if (review.path("paragraph_quotes").isArray()) {
                payload.put("paragraph_quotes", review.path("paragraph_quotes"));
            }
            if (review.path("fact_findings").isArray()) {
                payload.put("fact_findings", review.path("fact_findings"));
            }
        }
        return payload;
    }

    private static ObjectNode qualityReport(ObjectNode article, JsonNode plan, JsonNode review,
                                            ArticleQualityGate.Report report, NewsArticleBody evidence,
                                            String candidateTitle, ArticleClaimCompiler.Compiled compiled) {
        var node = JSON.createObjectNode();
        node.put("schema", "heron-article-quality/1");
        node.put("generated_at", Instant.now().toString());
        node.put("model", MODEL);
        node.put("source_url", evidence.url());
        node.put("candidate_title", candidateTitle);
        node.put("title", article.path("title").asString(""));
        node.set("brief", plan);
        node.set("review", review);
        var scores = node.putObject("scores");
        scores.put("deterministic", report.deterministicScore());
        scores.put("editorial", report.editorialScore());
        scores.put("combined", report.combinedScore());
        scores.put("grade", report.grade());
        scores.put("pass", report.pass());
        var dimensions = node.putObject("dimensions");
        report.dimensions().forEach(dimensions::put);
        var checks = node.putArray("checks");
        for (var check : report.checks()) {
            checks.addObject().put("id", check.id()).put("weight", check.weight())
                .put("value", check.value()).put("passed", check.value() >= 0.99)
                .put("hard", check.hard()).put("detail", check.detail());
        }
        var hard = node.putArray("hard_violations");
        report.hardViolations().forEach(hard::add);
        var mustFix = node.putArray("must_fix");
        report.mustFix().forEach(mustFix::add);
        var hints = node.putArray("repair_hints");
        report.repairHints().forEach(hints::add);
        node.put("summary", report.summary());
        node.put("contract", "article-v2");
        if (compiled != null) {
            node.set("v2", compiled.qualitySummary());
            node.set("v2_audit", compiled.auditJson());
            node.set("evidence_snapshot", compiled.snapshotJson());
        }
        node.put("ai_generated", true);
        node.put("original", false);
        node.put("image_usage", "illustration");
        return node;
    }

    private static String label(String part) {
        return switch (part) {
            case "title" -> "标题";
            case "paragraph" -> "正文";
            case "image" -> "配图";
            default -> "内容";
        };
    }

    private JsonNode call(String system, String input) {
        return call(system, input, null);
    }

    private JsonNode call(String system, String input, ModelBudget budget) {
        for (int attempt = 0; attempt < 2; attempt++) {
            Duration remaining = budget == null ? null : budget.nextCall();
            String answer = llm.chatWithoutUsage(system, attempt == 0 ? input : input + "\n\n只输出 JSON，不要解释。", MODEL, remaining);
            if (budget != null) budget.remaining();
            if (answer == null || answer.isBlank() || answer.length() > 32000) {
                if (attempt == 0) {
                    log.warn("图文模型返回空或超限，重试一次");
                    continue;
                }
                throw denied("article_auto_model_response", "模型返回空或超限");
            }
            try {
                return JSON.readTree(ModelJson.unwrap(answer));
            } catch (JacksonException e) {
                if (attempt == 0) {
                    log.warn("图文模型返回不是合法 JSON，重试一次");
                    continue;
                }
                throw denied("article_auto_model_response", "模型返回内容不是合法 JSON");
            }
        }
        throw denied("article_auto_model_response", "模型返回内容不是合法 JSON");
    }

    /** 单次阶段执行共用请求数和剩余时限，JSON 重试、坏候选补试也计入。 */
    private static final class ModelBudget {
        private final String stage;
        private final int maxCalls;
        private final long deadline;
        private int calls;

        private ModelBudget(String stage, int maxCalls, Duration duration) {
            this.stage = stage;
            this.maxCalls = maxCalls;
            this.deadline = System.nanoTime() + duration.toNanos();
        }

        private Duration nextCall() {
            Duration left = remaining();
            if (calls >= maxCalls) throw exhausted("已达到 " + maxCalls + " 次模型请求上限");
            // 剩余时间不够一次完整重写时，按预算耗尽收口：照发请求只会被 HTTP 超时打断，
            // 失败原因就变成 model_failed，把“预算用完”误报成“模型挂了”。
            if (left.compareTo(MIN_CALL_TIME) < 0) throw exhausted("剩余时间不足一次完整调用");
            calls++;
            return left;
        }

        private Duration remaining() {
            long nanos = deadline - System.nanoTime();
            if (nanos <= 0) throw exhausted("已达到阶段耗时上限");
            return Duration.ofNanos(nanos);
        }

        private HeronBusinessException exhausted(String reason) {
            log.info("图文模型预算耗尽 stage={} calls={} reason={}", stage, calls, reason);
            return denied("article_auto_model_budget", "模型预算闸：" + stage + " " + reason);
        }
    }

    private static HeronBusinessException denied(String code, String message) {
        return new HeronBusinessException(409, code, message);
    }

    /** 仅在显式指定调试目录时落盘中间态，便于复盘模型为什么被退稿；生产默认不写。 */
    private static void dump(String name, JsonNode node) {
        String dir = System.getProperty("heron.article.debug-dir");
        if (dir == null || dir.isBlank()) return;
        try {
            var path = java.nio.file.Path.of(dir);
            java.nio.file.Files.createDirectories(path);
            java.nio.file.Files.writeString(path.resolve(name + ".json"),
                JSON.writerWithDefaultPrettyPrinter().writeValueAsString(node), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("图文中间态落盘失败 name={} reason={}", name, e.getClass().getSimpleName());
        }
    }

    private static String resource(String path) {
        try (InputStream stream = ArticleAutoContent.class.getResourceAsStream(path)) {
            if (stream == null) throw new IllegalStateException("缺少提示词资源 " + path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("提示词资源不可读 " + path, e);
        }
    }

    /** 提示词指纹进入阶段缓存键；提示词文件变化时自动失效，不依赖人工改版本号。 */
    static String planPromptVersion() {
        return fingerprint(PROFILE_SYSTEM + "\n" + PLAN_SYSTEM + "\n" + PLAN_REPAIR_SYSTEM);
    }

    static String draftPromptVersion() {
        return fingerprint("draft-gates/3\n" + PROFILE_SYSTEM + "\n" + DRAFT_SYSTEM + "\n" + REPAIR_SYSTEM);
    }

    static String auditPromptVersion() {
        return fingerprint("local-repair/9\n" + REVIEW_CORE + "\n"
            + String.join("\u0000", REVIEW_RUBRICS.values()) + "\n"
            + LOCAL_REVIEW_ADDENDUM + "\n"
            + LOCAL_EDITORIAL_REPAIR_SYSTEM + "\n" + LOCAL_NUMBER_REPAIR_SYSTEM + "\n" + REPAIR_SYSTEM);
    }

    /** 修复轮数进入阶段缓存键；配置变化不能复用旧初稿/审核产物。 */
    int repairRounds() {
        return repairRounds;
    }

    private static String fingerprint(String value) {
        return DigestUtil.sha256Hex(value.getBytes(StandardCharsets.UTF_8)).substring(0, 16);
    }

    /** 视觉候选提供者：V3 visual.acquire 与首页审核共用，便于复用已冻结候选。 */
    @FunctionalInterface
    interface VisualPlanner {
        Map<Integer, List<ArticleImageSources.Candidate>> acquire(JsonNode draft, String provider);
    }

    /**
     * 策划阶段冻结包：计划、账号画像、文章格式和正文都随阶段输出，后续节点不再重新解析或重新选择。
     */
    record PlanStage(JsonNode plan, AccountProfileSnapshot profile, String account,
                     String source, String modelSource, ArticleFormatProfile format) {
        /** 未显式指定格式的调用方（首页单篇、历史测试）沿用默认档案。 */
        PlanStage(JsonNode plan, AccountProfileSnapshot profile, String account, String source, String modelSource) {
            this(plan, profile, account, source, modelSource, ArticleFormatProfile.standard());
        }
    }

    /** 一张已核验候选图：Selection 给组包重下载，rightsStatus 给版本冻结和发布准入。 */
    private record Pick(ArticleBundleService.Selection selection, String rightsStatus) { }

    record Result(ObjectNode article, Map<String, ArticleBundleService.Selection> picks, String reviewQuote,
                  ObjectNode qualityReport, ArticleClaimCompiler.Compiled v2) {
        /** 本实现每次请求都显式使用 MODEL，没有静默 fallback。 */
        String authorIdentity() {
            return "model:" + MODEL;
        }

        /** 兼容只关心发布物与质量报告的调用方；V2 编译结果可为空。 */
        Result(ObjectNode article, Map<String, ArticleBundleService.Selection> picks, String reviewQuote,
               ObjectNode qualityReport) {
            this(article, picks, reviewQuote, qualityReport, null);
        }
    }

    private record DraftResult(ObjectNode article, Map<String, ArticleBundleService.Selection> picks, String reviewQuote) { }
}
