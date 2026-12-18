package org.dromara.heron.article.pipeline;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.article.claim.ArticleClaimCompiler;
import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.article.image.IllustrationSource;
import org.dromara.heron.article.image.VisualImageSource;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.strategy.ArticleTopicStrategy;
import org.dromara.heron.article.quality.ArticleFormatSelector;
import org.dromara.heron.article.quality.ArticleQualityGate;
import org.dromara.heron.article.quality.ArticleVisualAudit;
import org.dromara.heron.article.workbench.ArticleVoiceService;
import org.dromara.heron.config.properties.ArticleClaimProperties;
import org.dromara.heron.domain.AccountProfileSnapshot;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.intake.profile.AccountProfileService;
import org.dromara.heron.intake.research.ArticleResearchPackage;
import org.dromara.heron.intake.research.EvidenceItem;
import org.dromara.heron.intake.research.SourceType;
import org.dromara.heron.intake.source.ArticleResearchBodyFetcher;
import org.dromara.heron.kernel.illustration.style.StyleCardRegistry;
import org.dromara.heron.kernel.visual.VisualRenderer;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.jsoup.Jsoup;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static org.dromara.heron.article.pipeline.ArticleModelCall.denied;

/**
 * 从已取证的公开正文生产头条可读稿。
 *
 * <p>链路：栏目画像 + 选题策划（骨架、边界、互动问题）→ 初稿 → 结构闸 → 事实/质量双审 →
 * 质量闸 → 定向修复（最多三轮）。事实闸只认原文引文；编辑闸把“能发”和“有人愿意看”分开度量。</p>
 *
 * <p>本类是门面：阶段实现分别在 {@link ArticlePlanner}、{@link ArticleDrafter}、
 * {@link ArticleAuditor}，修稿与配图在 {@link ArticleRepairer}、{@link ArticleVisuals}，
 * 提示词与模型调用在 {@link ArticlePrompts}、{@link ArticleModelCall}。</p>
 */
@Slf4j
@Service
class ArticleAutoContent {
    static final String MODEL = "deepseek/deepseek-v4.1-flash";
    /** 模型请求参数版本；温度、top_p、最大 token 等默认值变化时递增。 */
    static final String MODEL_PARAMS_VERSION = "model-params/default";
    /** 局部修订轮次：每轮只改一处可定位的问题，真实复核常连续暴露新问题，给 5 轮留出收敛空间。 */
    static final int REPAIR_ROUNDS = 2;

    static final Set<String> TOPICS = Set.of("technology", "life", "knowledge");
    static final Set<String> TITLE_FORMULAS = Set.of(
        "数字清单", "反转结论", "对比站队", "疑问悬念", "情绪共鸣", "实用指南", "判断分析");
    static final Set<String> SKELETONS = Set.of(
        "热点解读", "对比拆解", "清单指南", "痛点解法", "反差悬念", "机制解释", "冲突推进", "判断分析");
    static final Set<String> HOOK_TYPES = Set.of("fact", "contrast", "question", "scene");
    static final int MIN_PARAGRAPHS = 18;
    static final int MAX_PARAGRAPHS = 30;
    static final int MIN_IMAGE_PARAGRAPHS = 4;
    static final int MAX_IMAGE_PARAGRAPHS = 8;
    /** 段长与首段上限只在 {@link ArticleQualityGate} 定义一份，写稿闸与质量闸必须同源。 */
    static final int LEAD_MAX = ArticleQualityGate.LEAD_MAX;
    static final int MIN_PARAGRAPH = ArticleQualityGate.MIN_PARAGRAPH;
    static final int MAX_PARAGRAPH = ArticleQualityGate.MAX_PARAGRAPH;
    static final int MIN_BODY = 2200;
    static final int MAX_BODY = 3000;
    static final int OFFER_LIMIT = 8;
    /** 每段至少累积几张候选才停止兜底检索；单张候选一旦不可用整段就会失败。 */
    static final int MIN_OFFERS = 3;
    /** 审稿 must_fix 里以“第 N 段”开头的条目可以改写成单段修订目标。 */
    static final Pattern MUST_FIX_PARAGRAPH = Pattern.compile("^\\s*第\\s*(\\d{1,2})\\s*段");
    /** 审稿的删并区间：「第 4-6 段」「第4～6段」「第 4—6 段」都认。 */
    static final Pattern MUST_FIX_RANGE = Pattern.compile("第\\s*(\\d{1,2})\\s*[-–—~～]\\s*(\\d{1,2})\\s*段");
    /** 删并时点名保留的那一段：「保留第 4 段」。 */
    static final Pattern KEEP_PARAGRAPH = Pattern.compile("保留第\\s*(\\d{1,2})\\s*段");
    /** 审稿 target reason 点名整段删除：「删去第 N 段」。 */
    static final Pattern DELETE_PARAGRAPH = Pattern.compile("删去第\\s*(\\d{1,2})\\s*段");
    /** 中文双引号里的短语按引语核验，与 Claim 抽取保持同一规则。 */
    static final Pattern QUOTED = Pattern.compile("“([^”\\n]{4,120})”");
    /** 正文块编号是 p1..pN，直接映射到第 N 段。 */
    static final Pattern BLOCK_PARAGRAPH = Pattern.compile("^p(\\d{1,2})$");
    static final Pattern IMAGE_QUERY = Pattern.compile("[a-z0-9][a-z0-9 -]{2,79}");
    /** 事实强度词：草稿出现而证据卡 claim 没有时，说明把原文说满或说偏。 */
    static final Pattern CLAIM_STRENGTH = Pattern.compile(
        "唯一|只有一个|只能|只要|全都|全部|所有|任何|必然|根本|完全|彻底|从未|毫无|绝不|永远"
            + "|只(?:给|剩|在|靠|把|按|对|做|认|算)|一定(?:能|会|是|得|不)");
    static final String RESEARCH_BRIEF_PROMPT_VERSION = "research-brief-v1";

    private final OpenAiModelClient llm;
    private final ArticleImageSources images;
    private final int repairRounds;
    private final ArticleQualityGate quality = new ArticleQualityGate();
    private final ArticleClaimCompiler compiler = new ArticleClaimCompiler();
    /** 单测直接 new 时没有 Spring 配置，按默认窗口运行。 */
    @Autowired(required = false)
    private ArticleClaimProperties claimPolicy;
    /** 账号文风只在配置了 ACTIVE 版本时注入提示词；单测不注入。 */
    @Autowired(required = false)
    private ArticleVoiceService voiceProfiles;
    /** 跨图文/Vibe 的版本化账号画像；一次 Run 只解析一次并冻结，单测不注入。 */
    @Autowired(required = false)
    private AccountProfileService accountProfiles;
    /** concept 段插画生成链；单测不注入时 concept 降级检索链。 */
    @Autowired(required = false)
    private IllustrationSource illustration;
    /** 程序化绘图源；单测不注入时代码路线具名失败，旧计划仍走原检索/生成链。 */
    @Autowired(required = false)
    private VisualImageSource visualImageSource;
    /** 直接注入渲染器时的兼容入口：未装配程序化源时按需包装，供单测与外部装配使用。 */
    @Autowired(required = false)
    private VisualRenderer visualRenderer;
    private VisualImageSource fallbackVisualSource;
    /** 插画风格卡注册表；单测不注入时按 classpath 默认卡库扫描。 */
    @Autowired(required = false)
    private StyleCardRegistry styleCards;
    private StyleCardRegistry defaultStyleCards;
    /** 图文流水线策略；单测不注入时按默认 Run 级调用上限运行。 */
    @Autowired(required = false)
    private org.dromara.heron.config.properties.ArticlePipelineProperties pipelinePolicy;

    @Autowired
    ArticleAutoContent(OpenAiModelClient llm, ArticleImageSources images) {
        this(llm, images, REPAIR_ROUNDS);
    }

    ArticleAutoContent(OpenAiModelClient llm, ArticleImageSources images, int repairRounds) {
        this.llm = llm;
        this.images = images;
        this.repairRounds = Math.max(0, Math.min(5, repairRounds));
    }

    /** 以研究包为唯一写作输入：新闻走原站正文，数据集/趋势/知识包走写作证据闸。 */
    Result generate(String title, ArticleResearchPackage pkg, String bodySelector, String provider) {
        return generate(title, pkg, bodySelector, provider, null);
    }

    /**
     * 自动槽位带上账号。非新闻来源先过 {@link ArticleEvidenceText} 渲染成整句证据，证据不全直接退稿；
     * 之后与新闻同一条策划 → 初稿 → 视觉 → 审核链路，引文闸与数字闸一条不少。
     */
    Result generate(String title, ArticleResearchPackage pkg, String bodySelector, String provider, String account) {
        return generate(title, pkg, bodySelector, provider, null, account);
    }

    /** 以研究包为唯一写作输入；知识包整篇默认走知识链，段落显式 image_role 覆盖。 */
    Result generate(String title, ArticleResearchPackage pkg, String bodySelector, String provider,
                    String knowledgeProvider, String account) {
        if (pkg == null) throw denied("article_auto_package", "研究包为空");
        if (!SourceType.isNews(pkg.sourceType())) {
            // 非新闻不再一律套 standard：按证据形态（数据集/趋势→data-story，知识包→knowledge）选格式。
            ArticleFormatProfile format = ArticleFormatProfile.resolve(
                ArticleFormatSelector.select(title, null, null, pkg.sourceType()));
            boolean knowledgeDefault = SourceType.KNOWLEDGE_PACK.equals(pkg.sourceType());
            return generate(title, ArticleEvidenceText.render(pkg), pkg.fetchedAt(), provider, knowledgeProvider,
                knowledgeDefault, account, format);
        }
        if (!pkg.newsBodyReadable()) {
            throw denied("article_auto_body_unreadable", "新闻正文不可读: " + pkg.bodyStatus());
        }
        return generate(title, toLegacyBody(pkg), bodySelector, provider, knowledgeProvider, account);
    }

    /**
     * 非新闻证据写作：证据文本是策划 body、Claim 编译与修复定位的唯一事实源，研究简报只指路。
     * 走六阶段同一组方法，审核使用冻结证据做定向修复。
     */
    Result generate(String title, ArticleEvidenceText.Rendered evidence, LocalDateTime fetchedAt, String provider,
                    String account, ArticleFormatProfile format) {
        return generate(title, evidence, fetchedAt, provider, null, account, format);
    }

    /** 非新闻证据写作：可指定知识链，历史与科学类段落按用途换源。 */
    Result generate(String title, ArticleEvidenceText.Rendered evidence, LocalDateTime fetchedAt, String provider,
                    String knowledgeProvider, String account, ArticleFormatProfile format) {
        return generate(title, evidence, fetchedAt, provider, knowledgeProvider, false, account, format);
    }

    /** 非新闻证据写作：可指定整篇是否默认走知识链（如知识包文章）。 */
    Result generate(String title, ArticleEvidenceText.Rendered evidence, LocalDateTime fetchedAt, String provider,
                    String knowledgeProvider, boolean knowledgeDefault, String account, ArticleFormatProfile format) {
        AccountProfileSnapshot profile = resolveFrozenProfile(account);
        PlanStage planned = planStage(title, evidence.text(), evidence.brief(), account, profile, format);
        NewsArticleBody body = evidence.body(fetchedAt);
        JsonNode draft = draftStage(title, body, planned);
        var offers = visualStage(draft, provider, knowledgeProvider, knowledgeDefault);
        return auditStage(title, body, planned, draft, offers, provider, knowledgeProvider, knowledgeDefault,
            List.of(evidence.text()));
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
        return generate(title, evidence, bodySelector, provider, null, account);
    }

    /** 旧入口带知识链：按段落用途在两条图源链之间分流。 */
    Result generate(String title, NewsArticleBody evidence, String bodySelector, String provider,
                    String knowledgeProvider, String account) {
        PlanStage planned = planStage(title, evidence, bodySelector, account);
        JsonNode draft = draftStage(title, evidence, planned);
        // 旧入口仍是一条命令跑完；六阶段 DAG 会分别调用 planStage/draftStage/visualStage/auditStage。
        VisualPlanner legacyPlanner = new VisualPlanner() {
            @Override
            public Map<Integer, List<ArticleImageSources.Candidate>> acquire(JsonNode d, String p) {
                return visualStage(d, p, knowledgeProvider, false);
            }
        };
        return auditStage(title, evidence, planned, draft, legacyPlanner, provider, knowledgeProvider, false, null);
    }

    /**
     * 策划阶段：冻结账号画像，产出编辑简报。
     *
     * <p>它不再负责写稿和搜图，的 {@code editorial.plan} 节点直接消费本方法。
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
        return planner().planStage(title, source, researchBrief, account, frozenProfile, format);
    }

    /** 带人工「一句话意图」的策划：意图参与角度与承诺，事实仍只来自语料。 */
    PlanStage planStage(String title, String source, String researchBrief, String intent, String account,
                        AccountProfileSnapshot frozenProfile, ArticleFormatProfile format) {
        return planStage(title, source, researchBrief, intent, account, frozenProfile, format, null);
    }

    /** 带题材策略的策划：策略定义随策划输入下发，自动与人工选择走同一入口。 */
    PlanStage planStage(String title, String source, String researchBrief, String intent, String account,
                        AccountProfileSnapshot frozenProfile, ArticleFormatProfile format,
                        ArticleTopicStrategy topicStrategy) {
        return planStage(title, source, researchBrief, intent, account, frozenProfile, format, topicStrategy, Map.of());
    }

    /** 带题材策略与近期已用方向摘要的策划：摘要只作防重复参考，不改变闸与语料。 */
    PlanStage planStage(String title, String source, String researchBrief, String intent, String account,
                        AccountProfileSnapshot frozenProfile, ArticleFormatProfile format,
                        ArticleTopicStrategy topicStrategy, Map<String, Integer> recentVisualDirections) {
        return planner().planStage(title, source, researchBrief, intent, account, frozenProfile, format, topicStrategy,
            recentVisualDirections);
    }

    /**
     * 多来源研究简报：模型只整理冻结语料里的事实与冲突，不补外部知识。
     *
     * <p>产物是结构化 JSON；计划阶段把它作为编辑依据。失败时不静默降级，
     * 否则“多来源研究”会退化成单来源改写而没有任何痕迹。
     */
    String researchBriefStage(String corpus, int sourceCount) {
        return planner().researchBriefStage(corpus, sourceCount);
    }

    /**
     * 初稿阶段：只写正文和配图意图，不搜图、不做事实审核。
     *
     * <p>结构闸仍在写稿后立即执行；修复提示词只修结构，避免把图片可用性问题混进写稿阶段。
     */
    JsonNode draftStage(String title, NewsArticleBody evidence, PlanStage planned) {
        return drafter().draftStage(title, evidence, planned);
    }

    /**
     * 最小修订稿：复用冻结证据与已冻结初稿，一次最小修订消除复述段、拆长句并守住冻结结构。
     * 不重新抓取来源、不重新调用策划模型。
     */
    JsonNode reviseDraftStage(String title, NewsArticleBody evidence, PlanStage planned, JsonNode original) {
        return drafter().reviseDraftStage(title, evidence, planned, original);
    }

    /** 视觉候选：按初稿的 image_query 搜图，返回按段落分组的候选；不做最终选图。 */
    Map<Integer, List<ArticleImageSources.Candidate>> visualStage(JsonNode draft, String provider) {
        return visuals().buildOffers(draft, provider);
    }

    /** 按段落用途检索候选：历史、科学类段落走知识链，其余走通用链。 */
    Map<Integer, List<ArticleImageSources.Candidate>> visualStage(JsonNode draft, String provider,
                                                                  String knowledgeProvider) {
        return visualStage(draft, provider, knowledgeProvider, false);
    }

    /** 按段落用途检索候选；{@code knowledgeDefault} 为真时整篇默认走知识链。 */
    Map<Integer, List<ArticleImageSources.Candidate>> visualStage(JsonNode draft, String provider,
                                                                  String knowledgeProvider, boolean knowledgeDefault) {
        return visuals().buildOffers(draft, provider, knowledgeProvider, knowledgeDefault);
    }

    /** 旧写稿入口保留原有整稿修复方式。 */
    private Result auditStage(String title, NewsArticleBody evidence, PlanStage planned, JsonNode draft,
                              VisualPlanner visualPlanner, String provider, String knowledgeProvider,
                              boolean knowledgeDefault, List<String> frozenSources) {
        return auditor().auditStage(title, evidence, planned, draft, visualPlanner, provider, knowledgeProvider,
            knowledgeDefault, frozenSources);
    }

    /** 六阶段图审核使用已冻结的语料和视觉候选。 */
    Result auditStage(String title, NewsArticleBody evidence, PlanStage planned, JsonNode draft,
                      Map<Integer, List<ArticleImageSources.Candidate>> frozenOffers, String provider,
                      List<String> frozenSources) {
        return auditStage(title, evidence, planned, draft, frozenOffers, provider, null, false, frozenSources);
    }

    /** 六阶段图审核使用已冻结的语料和视觉候选；候选重搜时按知识链分流。 */
    Result auditStage(String title, NewsArticleBody evidence, PlanStage planned, JsonNode draft,
                      Map<Integer, List<ArticleImageSources.Candidate>> frozenOffers, String provider,
                      String knowledgeProvider, List<String> frozenSources) {
        return auditStage(title, evidence, planned, draft, frozenOffers, provider, knowledgeProvider, false,
            frozenSources);
    }

    /** 六阶段图审核：带整篇默认知识链开关。 */
    Result auditStage(String title, NewsArticleBody evidence, PlanStage planned, JsonNode draft,
                      Map<Integer, List<ArticleImageSources.Candidate>> frozenOffers, String provider,
                      String knowledgeProvider, boolean knowledgeDefault, List<String> frozenSources) {
        return auditStage(title, evidence, planned, draft, frozenOffers, provider, knowledgeProvider, knowledgeDefault,
            frozenSources, null);
    }

    /** 六阶段图审核（带检查点/审稿复用挂钩）：失败也保留台账与最佳候选，重试从候选恢复。 */
    Result auditStage(String title, NewsArticleBody evidence, PlanStage planned, JsonNode draft,
                      Map<Integer, List<ArticleImageSources.Candidate>> frozenOffers, String provider,
                      String knowledgeProvider, boolean knowledgeDefault, List<String> frozenSources,
                      AuditHooks hooks) {
        return auditor().auditStage(title, evidence, planned, draft, (candidate, source) -> frozenOffers, provider,
            knowledgeProvider, knowledgeDefault, List.copyOf(frozenSources), hooks);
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
        return ArticlePlanner.sourceForModel(source, claimPolicy);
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

    /**
     * 审稿系统提示词 = 公共事实/配图契约 + 冻结格式自己的编辑 rubric。
     *
     * <p>不同格式的叙事承诺不同，评分只能按本格式的承诺判；事实与证据边界仍全局统一。
     */
    static String reviewSystem(ArticleFormatProfile format) {
        return ArticlePrompts.reviewSystem(format);
    }

    /** 局部修订复审：公共契约 + 本格式 rubric + 局部修订输出要求。 */
    static String localReviewSystem(ArticleFormatProfile format) {
        return ArticlePrompts.localReviewSystem(format);
    }

    /**
     * 标题候选确定性打分并按分数排序：只排序并写入 score，不改写候选文本，契约仍是“从候选中选”。
     * 分数进质量报告，便于之后对照点击表现调整权重。
     */
    static void rankTitleCandidates(JsonNode plan, String source) {
        ArticlePlanner.rankTitleCandidates(plan, source);
    }

    /** 满分 100：引文可定位 20、长度 30、前 16 字有主体或数字 25、公式信号 25。引文不可定位直接 0 分。 */
    static int titleScore(String text, String formula, String evidenceQuote, String source) {
        return ArticlePlanner.titleScore(text, formula, evidenceQuote, source);
    }

    /** 解析 provider 链；单值仍按只有一项的链处理，未知项直接拒绝。 */
    static List<String> imageProviders(String provider) {
        return ArticleVisuals.imageProviders(provider);
    }

    /** 单测按方法名反射核对配图候选组装；实现见 {@link ArticleVisuals}。 */
    Map<Integer, List<ArticleImageSources.Candidate>> buildOffers(JsonNode draft, String provider) {
        return visuals().buildOffers(draft, provider);
    }

    /** 单测按方法名反射核对选图顺延；实现见 {@link ArticleVisuals}。 */
    ArticleVisuals.Pick usablePick(List<ArticleImageSources.Candidate> slot, int option,
                                   Set<String> used, List<Long> usedHashes, int paragraph) {
        return visuals().usablePick(slot, option, used, usedHashes, paragraph);
    }

    /** 把图源许可收敛为发布链认识的授权状态；未知一律 UNKNOWN，由发布准入拒绝。 */
    static String rightsStatus(String license) {
        return ArticleVisuals.rightsStatus(license);
    }

    /** 把 无据 Claim 与文体闸的模板腔命中映射成单段修复目标；块级覆盖 Claim 属于覆盖指标，不驱动改写。 */
    static List<ReviewTarget> claimRepairTargets(ArticleClaimCompiler.Compiled compiled) {
        return ArticleRepairer.claimRepairTargets(compiled);
    }

    /** 提示词指纹进入阶段缓存键；提示词文件变化时自动失效，不依赖人工改版本号。 */
    static String planPromptVersion() {
        return ArticlePrompts.planPromptVersion();
    }

    static String draftPromptVersion() {
        return ArticlePrompts.draftPromptVersion();
    }

    static String auditPromptVersion() {
        return ArticlePrompts.auditPromptVersion();
    }

    /** 修复轮数进入阶段缓存键；配置变化不能复用旧初稿/审核产物。 */
    int repairRounds() {
        return repairRounds;
    }

    private ArticleModelCall model() {
        int cap = pipelinePolicy == null
            ? org.dromara.heron.config.properties.ArticlePipelineProperties.DEFAULT_MAX_MODEL_CALLS_PER_RUN
            : pipelinePolicy.getMaxModelCallsPerRun();
        return new ArticleModelCall(llm, cap);
    }

    /** 审核阶段持久化挂钩：检查点、审稿缓存由六阶段节点实现；旧入口不传，保持原行为。 */
    interface AuditHooks {
        /** 同一候选稿与同一审稿提示词配置已成功审过时返回旧审稿 JSON，避免重试重复付费。 */
        default JsonNode cachedReview(String reviewKey) {
            return null;
        }

        /** 记下本次审稿 JSON 供同候选重试复用。 */
        default void rememberReview(String reviewKey, JsonNode review) {
        }

        /** 每轮审核或修复后的结构化检查点；失败也必须落盘。 */
        default void checkpoint(AuditCheckpoint checkpoint) {
        }
    }

    /** 一轮审核（或修复后）的检查点：携带引用和结构化摘要，原始大对象由节点内容寻址落产物。 */
    record AuditCheckpoint(int round, JsonNode draft, JsonNode review, ArticleQualityGate.Report report,
                           ArticleClaimCompiler.Compiled compiled, DraftResult result,
                           ArticleVisualAudit.Report visualAudit,
                           Map<Integer, List<ArticleImageSources.Candidate>> offers,
                           List<String> issues, String failureCode, boolean eligible, String action) { }

    private ArticlePlanner planner() {
        return new ArticlePlanner(model(), claimPolicy, styleRegistry());
    }

    private StyleCardRegistry styleRegistry() {
        if (styleCards != null) return styleCards;
        if (defaultStyleCards == null) defaultStyleCards = new StyleCardRegistry();
        return defaultStyleCards;
    }

    private ArticleDrafter drafter() {
        return new ArticleDrafter(model(), repairRounds, voiceProfiles);
    }

    private ArticleVisuals visuals() {
        return new ArticleVisuals(images, illustration, visualSource());
    }

    private ArticleAuditor auditor() {
        return new ArticleAuditor(model(), images, illustration, visualSource(), quality, compiler, repairRounds,
            voiceProfiles, claimPolicy);
    }

    private VisualImageSource visualSource() {
        if (visualImageSource != null) return visualImageSource;
        if (visualRenderer == null) return null;
        if (fallbackVisualSource == null) fallbackVisualSource = new VisualImageSource(visualRenderer);
        return fallbackVisualSource;
    }

    /** 视觉候选提供者：visual.acquire 与首页审核共用，便于复用已冻结候选。 */
    @FunctionalInterface
    interface VisualPlanner {
        Map<Integer, List<ArticleImageSources.Candidate>> acquire(JsonNode draft, String provider);

        /**
         * 按用途检索候选：历史、科学类段落走知识链，其余走通用链。
         *
         * @param knowledgeProvider 知识链；空时全部段落都用通用链
         */
        default Map<Integer, List<ArticleImageSources.Candidate>> acquire(JsonNode draft, String provider,
                                                                          String knowledgeProvider) {
            return acquire(draft, provider);
        }

        /**
         * 按用途检索候选：历史、科学类段落走知识链；整篇默认知识链时，未显式写 {@code scene}
         * 的段落也走知识链。
         *
         * @param knowledgeProvider 知识链；空时全部段落都用通用链
         * @param knowledgeDefault  整篇默认走知识链
         */
        default Map<Integer, List<ArticleImageSources.Candidate>> acquire(JsonNode draft, String provider,
                                                                          String knowledgeProvider,
                                                                          boolean knowledgeDefault) {
            return acquire(draft, provider);
        }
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

    record Result(ObjectNode article, Map<String, ArticleBundleService.Selection> picks, String reviewQuote,
                  ObjectNode qualityReport, ArticleClaimCompiler.Compiled claim, JsonNode reviewedDraft,
                  Map<Integer, List<ArticleImageSources.Candidate>> reviewedOffers) {
        /** 本实现每次请求都显式使用 MODEL，没有静默 fallback。 */
        String authorIdentity() {
            return "model:" + MODEL;
        }

        /** 兼容只关心发布物与质量报告的调用方；Claim 编译结果可为空。 */
        Result(ObjectNode article, Map<String, ArticleBundleService.Selection> picks, String reviewQuote,
               ObjectNode qualityReport) {
            this(article, picks, reviewQuote, qualityReport, null, null, Map.of());
        }
    }

    record DraftResult(ObjectNode article, Map<String, ArticleBundleService.Selection> picks, String reviewQuote,
                       Map<String, ArticleVisualAudit.ImageMetric> imageMetrics) { }

    record RepairTarget(int paragraph, String text, EvidenceSpan evidence) {
        boolean sameBlocker(RepairTarget other) {
            if (paragraph != other.paragraph || !text.equals(other.text)) return false;
            if (evidence == null || other.evidence == null) return evidence == other.evidence;
            return evidence.source() == other.evidence.source()
                && evidence.start() < other.evidence.end() && other.evidence.start() < evidence.end();
        }
    }

    record EvidenceSpan(int source, int start, int end) { }

    record ReviewTarget(int paragraph, String reason) { }

    record SentencePatch(int paragraph, int start, int end, String replacement) { }

    record LocalRepair(ObjectNode draft, String kind, Set<RepairTarget> targets) { }

    /** 数字闸失败：保留段号供局部修订定位；对外仍是内容审核闸的同一错误码与文案。 */
    static final class NumberGateException extends HeronBusinessException {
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
}
