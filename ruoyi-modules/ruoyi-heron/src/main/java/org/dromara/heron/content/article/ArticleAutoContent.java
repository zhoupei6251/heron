package org.dromara.heron.content.article;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.content.research.ArticleResearchBrief;
import org.dromara.heron.content.research.ArticleResearchPackage;
import org.dromara.heron.content.research.EvidenceItem;
import org.dromara.heron.content.research.SourceType;
import org.dromara.heron.api.contract.ToutiaoArticleContract;
import org.dromara.heron.config.properties.ArticleV2Properties;
import org.dromara.heron.content.article.application.ArticleVoiceService;
import org.dromara.heron.content.article.v2.ArticleV2Compiler;
import org.dromara.heron.content.article.v2.ArticleV2Gate;
import org.dromara.heron.content.profile.AccountProfileService;
import org.dromara.heron.domain.AccountProfileSnapshot;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.kernel.support.ModelJson;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.dromara.heron.studio.media.MediaAssetStorage;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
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
    static final int REPAIR_ROUNDS = 3;

    private static final Set<String> TOPICS = Set.of("technology", "life", "knowledge");
    private static final Set<String> TITLE_FORMULAS = Set.of(
        "数字清单", "反转结论", "对比站队", "疑问悬念", "情绪共鸣", "实用指南", "判断分析");
    private static final Set<String> SKELETONS = Set.of(
        "热点解读", "对比拆解", "清单指南", "痛点解法", "反差悬念", "机制解释", "冲突推进", "判断分析");
    private static final Set<String> HOOK_TYPES = Set.of("fact", "contrast", "question", "scene");
    private static final int MIN_PARAGRAPHS = 6;
    private static final int MAX_PARAGRAPHS = 8;
    private static final int MIN_IMAGE_PARAGRAPHS = 3;
    private static final int MAX_IMAGE_PARAGRAPHS = 4;
    private static final int LEAD_MAX = 160;
    private static final int MIN_BODY = 1300;
    private static final int MAX_BODY = 2200;
    private static final int OFFER_LIMIT = 8;
    private static final Pattern DIGITS = Pattern.compile("\\d+[\\d.%年月日天]*");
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
    private static final String REVIEW_SYSTEM = resource("/prompt/toutiao-article/editorial-review.md");
    private static final String REPAIR_SYSTEM = resource("/prompt/toutiao-article/article-repair.md");
    private static final String RESEARCH_BRIEF_SYSTEM = resource("/prompt/toutiao-article/research-brief.md");
    static final String RESEARCH_BRIEF_PROMPT_VERSION = "research-brief-v1";

    private final OpenAiModelClient llm;
    private final ArticleImageSources images;
    private final int repairRounds;
    private final ArticleQualityGate quality = new ArticleQualityGate();
    private final ArticleV2Compiler compiler = new ArticleV2Compiler();
    /** 单测直接 new 时没有 Spring 配置，按默认窗口运行。 */
    @Autowired(required = false)
    private ArticleV2Properties v2Policy;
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
        this.repairRounds = Math.max(0, Math.min(3, repairRounds));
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
        JsonNode plan = call(planSystem, JSON.writeValueAsString(
            planInput(title, modelSource, researchBrief, frozenProfile, effectiveFormat)));
        dump("plan", plan);
        plan = ensurePlan(plan, source, effectiveFormat);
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
        JsonNode draft = call(draftSystem, JSON.writeValueAsString(Map.of(
            "topic", title, "brief", planned.plan(), "body", planned.modelSource())));
        dump("draft", draft);
        String repairSystem = planned.profile() != null
            ? profileAware(REPAIR_SYSTEM, planned.profile()) : voiceAware(REPAIR_SYSTEM, planned.account());
        repairSystem = formatAware(repairSystem, planned.format());
        return ensureDraftShape(draft, planned.modelSource(), planned.plan(), repairRounds, repairSystem,
            planned.format());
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
    Result auditStage(String title, NewsArticleBody evidence, PlanStage planned, JsonNode draft,
                      VisualPlanner visualPlanner, String provider) {
        JsonNode plan = planned.plan();
        String source = planned.source();
        String modelSource = planned.modelSource();
        ArticleFormatProfile format = planned.format() == null
            ? ArticleFormatProfile.standard() : planned.format();
        String repairSystem = planned.profile() != null
            ? profileAware(REPAIR_SYSTEM, planned.profile()) : voiceAware(REPAIR_SYSTEM, planned.account());
        repairSystem = formatAware(repairSystem, format);
        Map<Integer, List<ArticleImageSources.Candidate>> offers = Map.of();
        DraftResult result = null;
        JsonNode review = null;
        ArticleQualityGate.Report report = null;
        ArticleV2Compiler.Compiled compiled = null;
        String failureCode = "article_auto_quality";

        for (int round = 0; round <= repairRounds; round++) {
            List<String> issues = new ArrayList<>();
            // 搜图放在修复循环内：检索词在图库没有候选时退回让写稿模型换词，而不是整篇报废。
            try {
                offers = visualPlanner.acquire(draft, provider);
            } catch (HeronBusinessException e) {
                if (!e.getCode().startsWith("article_auto_")) throw e;
                failureCode = e.getCode();
                issues.add(e.getMessage());
            }
            if (issues.isEmpty()) {
                review = call(REVIEW_SYSTEM, JSON.writeValueAsString(Map.of(
                    "body", modelSource, "brief", plan, "draft", draft, "offers", offersPayload(offers))));
                dump("review-" + round, review);

                if (!review.path("pass").isBoolean()) {
                    failureCode = "article_auto_review_rejected";
                    issues.add("内容审核：模型返回缺少 pass 字段，无法解析");
                } else if (!review.path("pass").asBoolean()) {
                    failureCode = "article_auto_review_rejected";
                    issues.addAll(reviewIssues(review));
                } else {
                    try {
                        result = materialize(draft, plan, review, source, offers, provider);
                        report = quality.evaluate(result.article(), plan, source, review, title, format.limits());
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
                        }
                    } catch (HeronBusinessException e) {
                        if (!e.getCode().startsWith("article_auto_")) throw e;
                        failureCode = e.getCode();
                        issues.add(e.getMessage());
                        issues.addAll(reviewIssues(review));
                    }
                }
            }

            if (issues.isEmpty()) issues.add("未通过发布前审核，但模型没有给出具体原因");
            if (round == repairRounds) {
                throw denied(failureCode, "发布前闸：" + String.join("；", issues.stream().limit(6).toList()));
            }
            log.info("图文第 {} 轮审核未过，进入定向修复 issues={}", round + 1, issues.size());
            List<String> repairIssues = new ArrayList<>(issues);
            if (issues.stream().anyMatch(item -> item.contains("正文") && item.contains("字"))) {
                repairIssues.add("正文控制在 " + format.minBody() + "-" + format.maxBody() + " 字、"
                    + format.minParagraphs() + "-" + format.maxParagraphs()
                    + " 段，目标 " + Math.min(format.maxBody(), format.minBody() + 100)
                    + " 字以上；每段补一个原文已有的事实、机制、冲突或读者后果，不要用形容词和同义句凑字数。");
            }
            draft = call(repairSystem, JSON.writeValueAsString(repairPayload(modelSource, plan, draft, repairIssues, review)));
            draft = ensureDraftShape(draft, modelSource, plan, 1, repairSystem, format);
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
        ObjectNode qualityReport = qualityReport(result.article(), plan, review, report, evidence, title, compiled);
        qualityReport.put("format_profile_id", format.id());
        qualityReport.put("format_profile_version", format.version());
        qualityReport.put("format_profile_hash", format.contentHash());
        if (planned.profile() != null) {
            qualityReport.put("account_profile_version", planned.profile().version());
            qualityReport.put("account_profile_hash", planned.profile().contentHash());
        }
        return new Result(result.article(), result.picks(), result.reviewQuote(), qualityReport, compiled);
    }

    /** 策划案只修可修的引文/标题问题；题材不被看好时直接退稿，不硬拗。 */
    private JsonNode ensurePlan(JsonNode plan, String source, ArticleFormatProfile format) {
        for (int round = 0; ; round++) {
            try {
                validatePlan(plan, source, format);
                return plan;
            } catch (HeronBusinessException e) {
                if (!"article_auto_plan".equals(e.getCode()) || round >= 2) throw e;
                log.info("图文策划未过，进入定向修复：{}", e.getMessage());
                plan = call(PLAN_REPAIR_SYSTEM, JSON.writeValueAsString(Map.of(
                    "body", source, "brief", plan, "issues", List.of(e.getMessage()))));
                dump("plan-repair-" + round, plan);
            }
        }
    }

    private JsonNode ensureDraftShape(JsonNode draft, String source, JsonNode plan, int maxRounds, String repairSystem,
                                      ArticleFormatProfile format) {
        ArticleFormatProfile effectiveFormat = format == null ? ArticleFormatProfile.standard() : format;
        for (int round = 0; ; round++) {
            try {
                rejectDraftShape(draft, plan, source, effectiveFormat);
                return draft;
            } catch (HeronBusinessException e) {
                if (round >= maxRounds) throw e;
                log.info("图文初稿结构未过，进入定向修复：{}", e.getMessage());
                draft = call(repairSystem, JSON.writeValueAsString(repairPayload(source, plan, draft, List.of(
                    e.getMessage(),
                    "必须满足：" + shapeRule(effectiveFormat)
                        + "开头第一句必须是具体事件/数字/反差，第二段必须用事实兑现；每段至少新增一个信息点；"
                        + "title_formula 只能是数字清单|反转结论|对比站队|疑问悬念|情绪共鸣|实用指南|判断分析；hook_type 只能是 fact|contrast|question|scene，不改就沿用原值；"
                        + "至少一段回应 brief.counter；给出一个明确判断；最后一段最后一句必须是 brief.ending_question 原句。"))));
                dump("draft-shape-" + round, draft);
            }
        }
    }

    private static String defaultCaption(JsonNode plan, int paragraph) {
        for (var intent : plan.path("image_intents")) {
            if (intent.path("section").asInt(0) != paragraph) continue;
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
        if (source.length() < 350) throw denied("article_auto_source_short", "正文取证闸：原页缺乏可用正文，不能按热榜摘要写作");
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
     * 非默认格式才把结构块追加到提示词；默认档案保持原提示词，缓存键和历史行为不变。
     *
     * <p>块内明确“优先于上文默认结构”，避免与 draft-contract.md 的示例数字打架。
     */
    private String formatAware(String system, ArticleFormatProfile format) {
        if (format == null || format.isDefault()) return system;
        return system + "\n\n---\n\n## 本次文章格式（冻结档案 " + format.id()
            + "；优先于上文默认结构）\n- 叙事：" + format.narrative()
            + "\n- 允许的结构骨架：" + String.join("、", format.skeletons())
            + "\n- 段数：" + format.minParagraphs() + "-" + format.maxParagraphs() + " 段"
            + "\n- 正文：" + format.minBody() + "-" + format.maxBody() + " 字"
            + "\n- 标题 18-30 字、首段 100-160 字、其余每段 140-320 字、3-4 个 image_query 保持不变。";
    }

    /** 把冻结格式写进计划节点；后续改档案不回改已冻结计划。 */
    private void freezeFormatIntoPlan(JsonNode plan, ArticleFormatProfile format) {
        if (format == null || !(plan instanceof ObjectNode node)) return;
        node.put("format_profile_id", format.id());
        node.put("format_profile_version", format.version());
        node.put("format_profile_hash", format.contentHash());
    }

    /** 结构修复的硬规则文本；默认档案与历史提示词一致。 */
    private static String shapeRule(ArticleFormatProfile format) {
        int target = Math.min(format.maxBody(), format.minBody() + 100);
        return "标题18-30字；正文" + format.minParagraphs() + "-" + format.maxParagraphs()
            + "段、合计" + format.minBody() + "-" + format.maxBody() + "字（目标 "
            + target + " 字以上）；每段140-320字；首段100-160字；3-4个image_query；";
    }

    private ArticleV2Gate.Options v2Options(ArticleFormatProfile format) {
        ArticleFormatProfile effective = format == null ? ArticleFormatProfile.standard() : format;
        if (v2Policy == null) {
            return new ArticleV2Gate.Options(effective.minBody(), effective.maxBody(), 18, 30, 350);
        }
        if (effective.isDefault()) {
            return new ArticleV2Gate.Options(v2Policy.getMinBodyChars(), v2Policy.getMaxBodyChars(),
                v2Policy.getMinTitleChars(), v2Policy.getMaxTitleChars(), v2Policy.getMinSourceChars());
        }
        // 格式档案决定编辑契约；标题与来源下限仍沿用部署配置。
        return new ArticleV2Gate.Options(effective.minBody(), effective.maxBody(),
            v2Policy.getMinTitleChars(), v2Policy.getMaxTitleChars(), v2Policy.getMinSourceChars());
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
        if (!outline.isArray() || outline.size() < effective.minParagraphs()
            || outline.size() > effective.maxParagraphs()) {
            throw denied("article_auto_plan", "策划闸：结构推进点应为 " + effective.minParagraphs()
                + "-" + effective.maxParagraphs() + " 条（格式 " + effective.id() + "）");
        }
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
            if (length < 18 || length > 30 || !TITLE_FORMULAS.contains(formula) || !seenTitles.add(text)
                || quote.length() < 12 || quote.length() > 240 || !support) {
                throw denied("article_auto_plan", "策划闸：标题候选不合格（第 " + (i + 1)
                    + " 条，长度 " + length + "，公式 " + formula + "，引文可定位 " + support + "）");
            }
            seenFormulas.add(formula);
        }
        if (seenFormulas.size() < 3) throw denied("article_auto_plan", "策划闸：标题公式过于单一");
        var intents = plan.path("image_intents");
        if (intents.isArray()) {
            if (intents.size() < MIN_IMAGE_PARAGRAPHS || intents.size() > MAX_IMAGE_PARAGRAPHS) {
                throw denied("article_auto_plan", "策划闸：配图意图应为 3-4 条");
            }
            for (var intent : intents) {
                int section = intent.path("section").asInt(0);
                String query = intent.path("query").asString("").strip().toLowerCase();
                if (section < 1 || section > MAX_PARAGRAPHS || !IMAGE_QUERY.matcher(query).matches()) {
                    throw denied("article_auto_plan", "策划闸：配图意图的段落号或英文检索词不合规");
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
        if (evidenceCards.isArray() && !evidenceCards.isEmpty() && evidenceCards.size() != paragraphs.size()) {
            throw denied("article_auto_contract",
                "成稿结构闸：段落数应与证据卡数量一致（" + evidenceCards.size() + " 段）");
        }
        if (evidenceCards.isArray() && !evidenceCards.isEmpty()) {
            for (int i = 0; i < paragraphs.size(); i++) {
                int card = paragraphs.get(i).path("card").asInt(0);
                if (card != i + 1) {
                    throw denied("article_auto_contract", "成稿证据闸：第 " + (i + 1) + " 段 card 必须为 "
                        + (i + 1) + "，实际为 " + (card == 0 ? "空" : String.valueOf(card)));
                }
            }
        }
        int imageQueries = 0;
        int bodyLength = 0;
        for (int i = 0; i < paragraphs.size(); i++) {
            String text = paragraphs.get(i).path("text").asString("").strip();
            int length = ArticleQualityGate.codePoints(text);
            bodyLength += length;
            if (text.isEmpty()) throw denied("article_auto_contract", "成稿结构闸：第 " + (i + 1) + " 段不能为空");
            if (i == 0) {
                if (length < 100 || length > LEAD_MAX) {
                    throw denied("article_auto_contract", "成稿结构闸：首段长度 " + length + " 字，应为 100-" + LEAD_MAX + " 字");
                }
            } else if (length < 140 || length > 320) {
                throw denied("article_auto_contract", "成稿结构闸：第 " + (i + 1) + " 段长度 " + length + " 字不合规");
            }
            if (evidenceCards.isArray() && !evidenceCards.isEmpty()) {
                String claim = evidenceCards.get(i).path("claim").asString("");
                String quote = evidenceCards.get(i).path("quote").asString("");
                if (!ArticleQualityGate.containsQuote(source, quote)) {
                    throw denied("article_auto_contract", "成稿证据闸：第 " + (i + 1) + " 段证据卡引文无法在原文定位");
                }
                String stronger = strengthViolation(text, claim + " " + quote);
                if (stronger != null) {
                    throw denied("article_auto_contract", "成稿事实强度闸：第 " + (i + 1)
                        + " 段使用「" + stronger + "」，该段证据卡只允许「" + claim + "」；原文是「" + quote
                        + "」。只能写 claim 或更弱的表述，不能写「" + stronger + "」");
                }
            }
            String query = imageQuery(paragraphs.get(i));
            if (query != null) {
                imageQueries++;
                if (!IMAGE_QUERY.matcher(query).matches()) {
                    throw denied("article_auto_image_query", "配图闸：第 " + (i + 1) + " 段的图库检索词不合规");
                }
                String plannedQuery = plannedImageQuery(plan, i + 1);
                if (plannedQuery != null && !plannedQuery.equals(query)) {
                    throw denied("article_auto_image_query", "配图闸：第 " + (i + 1)
                        + " 段必须使用策划冻结的视觉检索词「" + plannedQuery + "」，不能改成「" + query + "」");
                }
            }
        }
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

    private Map<Integer, List<ArticleImageSources.Candidate>> buildOffers(JsonNode draft, String provider) {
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
                try {
                    found = new ArrayList<>(images.search(provider, candidateQuery));
                    if (!found.isEmpty()) break;
                    log.warn("图文配图检索无候选 paragraph={} query={}", paragraph, candidateQuery);
                } catch (HeronBusinessException e) {
                    // 图源搜索偶发 504/连接失败时继续尝试下一档兜底词；授权、参数等确定性错误直接上抛。
                    if (!"article_image_upstream".equals(e.getCode())) throw e;
                    upstreamFailure = e;
                    log.warn("图文配图检索瞬时失败，继续兜底 paragraph={} query={} reason={}",
                        paragraph, candidateQuery, e.getMessage());
                }
            }
            if (found.isEmpty()) {
                if (upstreamFailure != null) throw upstreamFailure;
                throw denied("article_auto_image_missing", "配图闸：第 " + paragraph + " 段的图库检索词「" + query
                    + "」没有候选图，换成更通用、可拍摄的英文具体名词（如 charging station、smartphone、office），不要品牌名和抽象词");
            }
            offers.put(paragraph, found.stream().limit(OFFER_LIMIT).toList());
        }
        return offers;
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
        if (value.contains("phone") || value.contains("iphone") || value.contains("app")) out.add("smartphone");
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
        if (!quotes.isArray() || quotes.size() != paragraphs.size()) {
            throw denied("article_auto_review_rejected", "内容审核闸：段落证据数量不匹配");
        }
        for (int i = 0; i < paragraphs.size(); i++) {
            String quote = quotes.get(i).asString("").strip();
            String text = paragraphs.get(i).path("text").asString("");
            // 下限与审稿提示词一致（12 字）；更短的引文不足以支撑一段事实，更长的引文通常是拼接。
            if (quote.length() < 12 || quote.length() > 240 || !ArticleQualityGate.supportsQuote(source, quote)) {
                throw denied("article_auto_review_rejected", "内容审核闸：第 " + (i + 1) + " 段证据无法在原文中定位");
            }
            var numbers = DIGITS.matcher(text);
            while (numbers.find()) {
                String token = numbers.group();
                if (!ArticleQualityGate.containsQuote(quote, token) && !ArticleQualityGate.containsQuote(titleQuote, token)) {
                    throw denied("article_auto_review_rejected", "内容审核闸：第 " + (i + 1) + " 段数字或日期缺少原文支持");
                }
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
                    captions.put(paragraph, defaultCaption(plan, paragraph));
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
        var article = JSON.createObjectNode().put("title", cleanText(draft.path("title").asString("")))
            .put("cover_asset_id", Integer.toString(coverParagraph))
            .put("cover_rights_status", rights.getOrDefault(coverParagraph, "UNKNOWN"));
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

    /**
     * 模型按视觉选的图可能下载回来是坏文件，或与已选图只差一个裁切；同段顺延到下一张可读且不近似的候选，
     * 避免到组包阶段才被去重闸拒绝、整条自动线白跑。
     */
    private Pick usablePick(List<ArticleImageSources.Candidate> slot, int option,
                            Set<String> used, List<Long> usedHashes, int paragraph) {
        for (int i = option - 1; i < slot.size(); i++) {
            var candidate = slot.get(i);
            String key = candidate.provider() + ":" + candidate.id();
            if (used.contains(key)) continue;
            try {
                var image = images.load(candidate.provider(), candidate.id());
                String rights = image == null ? "UNKNOWN" : rightsStatus(image.license());
                if (image != null) {
                    long hash = MediaAssetStorage.inspectImage(image.bytes()).differenceHash();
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
                log.warn("图文候选图不可用 paragraph={} provider={} id={} reason={}", paragraph,
                    candidate.provider(), candidate.id(), e.getMessage());
            }
        }
        throw denied("article_auto_image_missing", "配图闸：第 " + paragraph + " 段候选图均无法读取或与已选图重复");
    }

    /** 把图源许可收敛为发布链认识的授权状态；未知一律 UNKNOWN，由发布准入拒绝。 */
    private static String rightsStatus(String license) {
        String value = license == null ? "" : license.strip().toUpperCase(java.util.Locale.ROOT);
        return switch (value) {
            case "CC0", "PUBLIC_DOMAIN", "PUBLIC DOMAIN" -> "PUBLIC_DOMAIN";
            case "CC_BY", "CC_BY_SA", "CC-BY", "CC-BY-SA", "PEXELS", "LICENSED" -> "LICENSED";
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
                                            String candidateTitle, ArticleV2Compiler.Compiled compiled) {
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
        for (int attempt = 0; attempt < 2; attempt++) {
            String answer = llm.chatWithoutUsage(system, attempt == 0 ? input : input + "\n\n只输出 JSON，不要解释。", MODEL);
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
        return fingerprint(PROFILE_SYSTEM + "\n" + DRAFT_SYSTEM + "\n" + REPAIR_SYSTEM);
    }

    static String auditPromptVersion() {
        return fingerprint(REVIEW_SYSTEM + "\n" + REPAIR_SYSTEM);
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
                  ObjectNode qualityReport, ArticleV2Compiler.Compiled v2) {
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
