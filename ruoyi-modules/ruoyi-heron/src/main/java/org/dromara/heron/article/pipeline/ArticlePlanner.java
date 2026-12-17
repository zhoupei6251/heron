package org.dromara.heron.article.pipeline;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.heron.article.claim.ArticleClaimGate;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.strategy.ArticleTopicStrategy;
import org.dromara.heron.article.quality.ArticleQualityGate;
import org.dromara.heron.config.properties.ArticleClaimProperties;
import org.dromara.heron.domain.AccountProfileSnapshot;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.intake.research.ArticleResearchBrief;
import org.dromara.heron.kernel.illustration.style.StyleCardRegistry;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.dromara.heron.article.pipeline.ArticleAutoContent.PlanStage;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.CLAIM_STRENGTH;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.IMAGE_QUERY;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.QUOTED;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.SKELETONS;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.TITLE_FORMULAS;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.TOPICS;
import static org.dromara.heron.article.pipeline.ArticleModelCall.JSON;
import static org.dromara.heron.article.pipeline.ArticleModelCall.denied;
import static org.dromara.heron.article.pipeline.ArticleModelCall.dump;
import static org.dromara.heron.article.pipeline.ArticlePrompts.PLAN_REPAIR_SYSTEM;
import static org.dromara.heron.article.pipeline.ArticlePrompts.PLAN_SYSTEM;
import static org.dromara.heron.article.pipeline.ArticlePrompts.RESEARCH_BRIEF_SYSTEM;
import static org.dromara.heron.article.pipeline.ArticlePrompts.formatAware;
import static org.dromara.heron.article.pipeline.ArticlePrompts.planInput;
import static org.dromara.heron.article.pipeline.ArticlePrompts.profileAware;
import lombok.extern.slf4j.Slf4j;

/**
 * 策划阶段：选题与结构闸、标题候选评分、画像/格式冻结、研究简报与策划案定向修复。
 *
 * <p>闸只看冻结语料与冻结档案；修复只许改被点名的问题，选题闸已通过的字段原样保留。</p>
 */
@Slf4j(topic = "org.dromara.heron.article.pipeline.ArticleAutoContent")
final class ArticlePlanner {

    /** 一张证据卡能撑起的新信息上限；正文目标超过卡数×这个值就是注水。 */
    static final int BODY_PER_CARD = 300;

    /** 信息增量必须在前几张卡上兑现：读者只给开头几秒决定走不走。 */
    static final int DELTA_LEAD_CARDS = 2;

    private final ArticleModelCall model;
    private final ArticleClaimProperties claimPolicy;
    private final StyleCardRegistry styles;

    ArticlePlanner(ArticleModelCall model, ArticleClaimProperties claimPolicy) {
        this(model, claimPolicy, null);
    }

    ArticlePlanner(ArticleModelCall model, ArticleClaimProperties claimPolicy, StyleCardRegistry styles) {
        this.model = model;
        this.claimPolicy = claimPolicy;
        this.styles = styles == null ? new StyleCardRegistry() : styles;
    }

    /** 策划同时消费多来源研究简报：确认事实、冲突与推断只作为编辑依据，不替代原语料。 */
    PlanStage planStage(String title, String source, String researchBrief, String account,
                        AccountProfileSnapshot frozenProfile, ArticleFormatProfile format) {
        return planStage(title, source, researchBrief, null, account, frozenProfile, format);
    }

    /** 带人工「一句话意图」的策划：意图参与角度与承诺，语料仍是唯一事实来源。 */
    PlanStage planStage(String title, String source, String researchBrief, String intent, String account,
                        AccountProfileSnapshot frozenProfile, ArticleFormatProfile format) {
        return planStage(title, source, researchBrief, intent, account, frozenProfile, format, null);
    }

    /** 带题材策略的策划：题材定义进入策划输入，影响角度、叙事、证据与禁区，不替代语料。 */
    PlanStage planStage(String title, String source, String researchBrief, String intent, String account,
                        AccountProfileSnapshot frozenProfile, ArticleFormatProfile format,
                        ArticleTopicStrategy topicStrategy) {
        return planStage(title, source, researchBrief, intent, account, frozenProfile, format, topicStrategy, Map.of());
    }

    /** 带题材策略与近期已用方向摘要的策划：风格卡清单来自注册表，摘要只作防重复参考。 */
    PlanStage planStage(String title, String source, String researchBrief, String intent, String account,
                        AccountProfileSnapshot frozenProfile, ArticleFormatProfile format,
                        ArticleTopicStrategy topicStrategy, Map<String, Integer> recentVisualDirections) {
        if (!model.approvedModel()) throw denied("article_auto_model", "自动图文须使用批准的写作模型");
        ArticleFormatProfile effectiveFormat = format == null ? ArticleFormatProfile.standard() : format;
        String modelSource = sourceForModel(source, claimPolicy);
        String planSystem = frozenProfile != null ? profileAware(PLAN_SYSTEM, frozenProfile) : PLAN_SYSTEM;
        planSystem = formatAware(planSystem, effectiveFormat);
        JsonNode plan = model.call(planSystem,
            planInput(title, modelSource, researchBrief, intent, frozenProfile, effectiveFormat, topicStrategy,
                styles.all(), recentVisualDirections));
        dump("plan", plan);
        plan = ensurePlan(plan, source, effectiveFormat, frozenProfile);
        freezeIllustrationBriefs(plan);
        ArticleVisualContract.freezeVisualKinds(plan);
        ArticleVisualContract.freezeTopicIntoPlan(plan, topicStrategy == null ? "" : topicStrategy.id());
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
        JsonNode node = model.call(RESEARCH_BRIEF_SYSTEM, JSON.writeValueAsString(Map.of(
            "source_count", sourceCount, "corpus", modelCorpus)));
        return ArticleResearchBrief.from(node, sourceCount).toJson();
    }

    /** 策划案只修可修的引文/标题问题；题材不被看好时直接退稿，不硬拗。 */
    JsonNode ensurePlan(JsonNode plan, String source, ArticleFormatProfile format, AccountProfileSnapshot profile) {
        String repairSystem = formatAware(profile == null ? PLAN_REPAIR_SYSTEM : profileAware(PLAN_REPAIR_SYSTEM, profile), format);
        int unusableRepairs = 0;
        for (int round = 0; ; round++) {
            // 封面字段在每次校验前先按契约归一：合法值保留，缺省/写坏的用策划案兜底，不让可推导项耗修复轮次。
            freezeCoverBrief(plan);
            try {
                validatePlan(plan, source, format);
                return plan;
            } catch (HeronBusinessException e) {
                // 可修项一次报全，一轮修复逐条改完；仍不过再给两轮，共三轮后按实际原因退稿。
                if (!"article_auto_plan".equals(e.getCode()) || round >= 3) throw e;
                List<String> issues = e instanceof PlanIssuesException planIssues
                    ? planIssues.issues() : List.of(e.getMessage());
                log.info("图文策划未过，进入定向修复：{}", e.getMessage());
                Map<String, Object> repairInput = new LinkedHashMap<>();
                repairInput.put("body", source);
                repairInput.put("brief", plan);
                repairInput.put("issues", issues);
                repairInput.put("style_cards", ArticlePrompts.styleCardInputs(styles.all()));
                JsonNode repaired = model.call(repairSystem, JSON.writeValueAsString(repairInput));
                dump("plan-repair-" + round, repaired);
                // 模型偶尔把策划包在 {"brief":...} 里；取内层对象，不因此白耗一轮。
                if (!isPlan(repaired) && isPlan(repaired.path("brief"))) {
                    repaired = repaired.path("brief");
                }
                // 修复必须回一份策划案。模型偶尔把请求体原样回显（body/brief/issues），
                // 若直接采用，下一轮只会报「字段全空」，真正原因被掩盖；连续两轮拿不到案就具名退稿。
                if (!isPlan(repaired)) {
                    log.warn("图文策划修复未返回策划案 round={}", round);
                    if (++unusableRepairs >= 2) {
                        throw new HeronBusinessException(409, "article_auto_plan_repair_empty",
                            "策划修复连续 " + unusableRepairs + " 轮未返回策划案；拒因：" + String.join("；", issues));
                    }
                    continue;
                }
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
            }
        }
    }

    /** 修复返回的必须仍是策划案：有证据卡与骨架，而不是请求体回显或半截 JSON。 */
    static boolean isPlan(JsonNode node) {
        return node != null && node.isObject()
            && node.path("evidence_cards").isArray() && !node.path("evidence_cards").isEmpty()
            && !node.path("skeleton").asString("").isBlank();
    }

    /** 模型上下文窗口策略；只影响提示词，不影响 Claim 和审计用的完整正文。 */
    static String sourceForModel(String source, ArticleClaimProperties claimPolicy) {
        int max = claimPolicy == null ? 14000 : Math.max(4000, claimPolicy.getMaxModelSourceChars());
        return source.length() <= max ? source : source.substring(0, max);
    }

    void freezeProfileIntoPlan(JsonNode plan, AccountProfileSnapshot profile) {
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

    void freezeFormatIntoPlan(JsonNode plan, ArticleFormatProfile format) {
        if (format == null || !(plan instanceof ObjectNode node)) return;
        node.put("format_profile_id", format.id());
        node.put("format_profile_version", format.version());
        node.put("format_profile_hash", format.contentHash());
    }

    /** Claim 闸的编辑契约：篇幅取策划目标与格式区间的浮动带，标题与来源下限仍沿用部署配置。 */
    static ArticleClaimGate.Options claimOptions(ArticleFormatProfile format, ArticleClaimProperties claimPolicy,
                                              int bodyTarget, int cards) {
        ArticleFormatProfile effective = format == null ? ArticleFormatProfile.standard() : format;
        // 段数区间必须与结构闸同源：结构闸按卡数收窄，Claim 门禁却按格式下限判，卡少时 10-17 段
        // 会过结构闸和质量闸、却被 Claim 门禁恒定拒掉，而审计阶段没有补段入口。
        var limits = effective.limitsFor(bodyTarget, cards);
        int minTitle = claimPolicy == null ? 18 : claimPolicy.getMinTitleChars();
        int maxTitle = claimPolicy == null ? 30 : claimPolicy.getMaxTitleChars();
        int minSource = claimPolicy == null ? 350 : claimPolicy.getMinSourceChars();
        return new ArticleClaimGate.Options(limits.minBody(), limits.maxBody(), minTitle, maxTitle, minSource,
            limits.minParagraphs(), limits.maxParagraphs());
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

    void validatePlan(JsonNode plan, String source, ArticleFormatProfile format) {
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
        // 可修项一次报全：修复模型按编号逐条改，一轮改完；一次只报一条会让多条问题互相顶掉轮次。
        List<String> issues = new ArrayList<>();
        String skeleton = plan.path("skeleton").asString("");
        if (!SKELETONS.contains(skeleton) || !effective.skeletons().contains(skeleton)) {
            issues.add("结构骨架不在格式「" + effective.id() + "」白名单：" + skeleton
                + "；允许 " + String.join("/", effective.skeletons()));
        }
        String hook = ArticleQualityGate.normalize(plan.path("hook_fact").asString(""));
        if (hook.length() < 8 || hook.length() > 80 || !ArticleQualityGate.containsQuote(source, hook)) {
            issues.add("开场事实无法在原文中逐字定位（长度 " + hook.length() + "）");
        }
        for (String field : List.of("reader", "promise", "angle", "stakes", "counter")) {
            String value = plan.path(field).asString("").strip();
            if (value.isEmpty() || value.length() > 100) {
                issues.add(field + " 缺失或过长（当前 " + value.length() + " 字，要求 1-100）");
            }
        }
        String ending = ArticleQualityGate.normalize(plan.path("ending_question").asString("")).replace('?', '？');
        if (ending.length() < 6 || ending.length() > 60 || !ending.contains("？") || ending.contains("怎么看")) {
            issues.add("结尾互动问题必须是读者能凭经验回答的具体问句");
        }
        var outline = plan.path("outline");
        if (!outline.isArray() || outline.size() < effective.minCards()
            || outline.size() > effective.maxCards()) {
            issues.add("证据卡/结构推进点应为 " + effective.minCards() + "-" + effective.maxCards()
                + " 条（格式 " + effective.id() + "；每卡通常展开一到两段）");
        }
        // 篇幅由素材决定：一张证据卡最多撑起 BODY_PER_CARD 字，目标不得超出格式区间与素材上限。
        int cards = outline.isArray() ? outline.size() : 0;
        int targetHigh = Math.min(effective.maxBody(), cards * BODY_PER_CARD);
        freezeBodyTarget(plan, effective, cards);
        int bodyTarget = plan.path("body_target").asInt(0);
        if (cards * BODY_PER_CARD < effective.minBody()) {
            issues.add("证据卡 " + cards + " 张撑不起格式下限 " + effective.minBody()
                + " 字：加卡，或把 viral_potential 打到 7 以下退稿，不靠注水凑篇幅");
        } else if (bodyTarget < effective.minBody() || bodyTarget > targetHigh) {
            issues.add("body_target 应为 " + effective.minBody() + "-" + targetHigh
                + " 字（上限取证据卡数×" + BODY_PER_CARD + "）：素材不够就取下限");
        }
        collectDelta(plan, cards, issues);
        collectPlanQuotes(plan, source, issues);
        if (outline.isArray()) collectEvidenceCards(plan, outline.size(), source, issues);
        collectTitleIssues(plan, source, issues);
        collectImageIntentIssues(plan, outline.size(), effective, issues);
        collectVisualDirectionIssues(plan, issues);
        if (plan.has("cover_brief")) collectCoverBrief(plan.path("cover_brief"), issues);
        if (!issues.isEmpty()) throw new PlanIssuesException(issues);
    }

    /** 标题候选逐条报错：6-8 条里可能同时有几条超长或引文定位不上，一条一轮会耗尽修复轮次。 */
    private static void collectTitleIssues(JsonNode plan, String source, List<String> issues) {
        var titles = plan.path("title_candidates");
        if (!titles.isArray() || titles.size() < 6 || titles.size() > 8) {
            issues.add("标题候选应为 6-8 条");
            return;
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
            String reason = null;
            if (length < 18 || length > 30) reason = "长度 " + length + " 字，应为 18-30 字";
            else if (!TITLE_FORMULAS.contains(formula)) reason = "公式「" + formula + "」不在允许列表";
            else if (!seenTitles.add(text)) reason = "标题与前面的候选重复";
            else if (quote.length() < 12 || quote.length() > 240) reason = "evidence_quote 长度 " + quote.length() + "，应为 12-240";
            else if (!support) reason = "evidence_quote 无法在原文逐字定位";
            if (reason != null) {
                issues.add("标题候选第 " + (i + 1) + " 条不合格：" + reason);
                continue;
            }
            seenFormulas.add(formula);
        }
        if (seenFormulas.size() < 3) issues.add("标题公式过于单一");
    }

    /**
     * 信息增量进策划：1-3 条，每条必须挂到一张存在的证据卡上。
     * {@link ArticlePlan#fromLegacy} 读旧库策划时不走本校验；模型新产策划必须给出 delta。
     */
    static void collectDelta(JsonNode plan, int cards, List<String> issues) {
        JsonNode delta = plan.path("delta");
        if (delta.isMissingNode()) {
            issues.add("delta 缺失：新策划必须给出 1-3 条信息增量");
            return;
        }
        if (!delta.isArray() || delta.isEmpty() || delta.size() > 3) {
            issues.add("delta 应为 1-3 条信息增量");
            return;
        }
        boolean early = false;
        for (int i = 0; i < delta.size(); i++) {
            var item = delta.get(i);
            String point = item.path("point").asString("").strip();
            int card = deltaCard(item);
            if (point.length() < 8 || point.length() > 80) {
                issues.add("delta 第 " + (i + 1) + " 条的 point 应为 8-80 字");
            }
            if (card < 1 || card > cards) {
                issues.add("delta 第 " + (i + 1) + " 条必须指向 1-" + cards + " 号证据卡（card 填整数序号）");
            } else if (card <= DELTA_LEAD_CARDS) {
                early = true;
            }
        }
        // 增量埋在第十几段等于没有：读者在信息流里只看到标题和开头就决定走不走。
        if (!early) issues.add("至少一条 delta 要落在前 " + DELTA_LEAD_CARDS + " 张证据卡上（标题与首段要能兑现）");
    }

    /**
     * delta 指向的证据卡序号。字段叫 {@code card}；早期提示词叫 {@code claim}，与证据卡的断言文本同名，
     * 模型常把断言文本填进来，故只作旧存档兼容。只认整数或纯数字串，其余一律当 0 交给闸报错，不从文本里猜。
     */
    static int deltaCard(JsonNode item) {
        JsonNode node = item.has("card") ? item.path("card") : item.path("claim");
        if (node.isIntegralNumber()) return node.asInt(0);
        String text = node.asString("").strip();
        return text.matches("\\d{1,3}") ? Integer.parseInt(text) : 0;
    }

    /**
     * 策划没给 {@code body_target} 时按证据卡数补一个：卡数×每卡上限，夹进格式区间。
     * 旧策划（新字段出现前的存档、单测桩）不必因此退稿；模型给的值仍按区间校验。
     */
    static void freezeBodyTarget(JsonNode plan, ArticleFormatProfile format, int cards) {
        if (!(plan instanceof ObjectNode node) || node.path("body_target").asInt(0) > 0) return;
        int byCards = cards * BODY_PER_CARD;
        int target = Math.max(format.minBody(), Math.min(format.maxBody(), byCards));
        node.put("body_target", target);
    }

    private void collectImageIntentIssues(JsonNode plan, int outlineSize, ArticleFormatProfile format,
                                          List<String> issues) {
        var intents = plan.path("image_intents");
        if (!intents.isArray()) return;
        if (intents.size() < format.minImages() || intents.size() > format.maxImages()) {
            issues.add("配图意图应为 " + format.minImages() + "-" + format.maxImages() + " 条（格式 " + format.id() + "）");
        }
        for (int i = 0; i < intents.size(); i++) {
            var intent = intents.get(i);
            int section = intent.path("section").asInt(0);
            String query = intent.path("query").asString("").strip().toLowerCase();
            if (section < 1 || section > outlineSize || !IMAGE_QUERY.matcher(query).matches()) {
                issues.add("配图意图第 " + (i + 1) + " 条的卡号或英文检索词不合规");
            }
            String imageRole = intent.path("image_role").asString("").strip().toLowerCase(java.util.Locale.ROOT);
            if (!imageRole.isEmpty() && !java.util.Set.of("scene", "history", "science", "concept").contains(imageRole)) {
                issues.add("配图意图第 " + (i + 1) + " 条的 image_role 只能是 scene、history、science 或 concept");
            }
            if ("concept".equals(imageRole)) validateIllustrationBrief(intent, i, issues);
            else if (intent.has("illustration_brief")) {
                if (intent.path("illustration_brief").isObject()) validateIllustrationBrief(intent, i, issues);
                else issues.add("配图意图第 " + (i + 1) + " 条的 illustration_brief 必须是对象");
            }
            ArticleVisualContract.collectIntentIssues(plan, intent, i, issues, styles);
        }
    }

    /** concept 插画简报校验：字段名与共用域 {@code IllustrationBrief} 对齐，标注词受风格卡上限约束。 */
    private void validateIllustrationBrief(JsonNode intent, int index, List<String> issues) {
        String prefix = "配图意图第 " + (index + 1) + " 条的 illustration_brief ";
        JsonNode brief = intent.path("illustration_brief");
        if (!brief.isObject()) {
            issues.add(prefix + "缺失：image_role=concept 必须提供该对象");
            return;
        }
        if (brief.has("style_card")) {
            if (!textWithin(brief.path("style_card"), 64)) {
                issues.add(prefix + "style_card 必须是非空文本且不超过 64 字");
            } else if (!styles.ids().contains(brief.path("style_card").asString("").strip())) {
                issues.add(prefix + "style_card 未登记：" + brief.path("style_card").asString("").strip()
                    + "（article_illustration_style_card_unknown；可用风格卡：" + String.join("、", styles.ids()) + "）");
            }
        }
        if (!textWithin(brief.path("anchor"), 80)) issues.add(prefix + "anchor 必须是非空文本且不超过 80 字");
        if (!textWithin(brief.path("structure_type"), 40)) issues.add(prefix + "structure_type 必须是非空文本且不超过 40 字");
        if (!textWithin(brief.path("metaphor"), 120)) issues.add(prefix + "metaphor 必须是非空文本且不超过 120 字");
        JsonNode elements = brief.path("elements");
        if (!elements.isArray() || elements.isEmpty() || elements.size() > 6) {
            issues.add(prefix + "elements 应为 1-6 个非空画面元素");
        } else {
            for (JsonNode element : elements) {
                if (!textWithin(element, 40)) {
                    issues.add(prefix + "elements 每个元素须为不超过 40 字的非空文本");
                    break;
                }
            }
        }
        JsonNode labels = brief.path("labels");
        if (!labels.isArray() || labels.isEmpty() || labels.size() > 4) {
            issues.add(prefix + "labels 应为 1-4 个标注词");
        } else {
            for (JsonNode label : labels) {
                if (!textWithin(label, 6)) {
                    issues.add(prefix + "labels 每个标注词须为不超过 6 字的非空文本");
                    break;
                }
            }
        }
        if (brief.has("seed") && !brief.path("seed").isIntegralNumber()) {
            issues.add(prefix + "seed 必须是整数");
        }
    }

    private static boolean textWithin(JsonNode node, int max) {
        if (!node.isString()) return false;
        String value = node.asString("").strip();
        return !value.isEmpty() && value.length() <= max;
    }

    private static boolean textBetween(JsonNode node, int min, int max) {
        if (!node.isString()) return false;
        String value = node.asString("").strip();
        return value.length() >= min && value.length() <= max;
    }

    /**
     * 视觉方向闸：多候选（2-3 个不同风格卡）→ 选定一个 → 写清理由，防止全篇只用默认风格卡。
     * 候选与选定必须命中已登记的风格卡库；失败进 plan-repair 一轮修正，修不回按 article_auto_plan 拒绝。
     */
    private void collectVisualDirectionIssues(JsonNode plan, List<String> issues) {
        JsonNode direction = plan.path("visual_direction");
        if (!direction.isObject()) {
            issues.add("visual_direction 缺失（article_visual_direction_invalid）：新策划必须给出 2-3 个视觉方向候选、选定的风格卡与理由");
            return;
        }
        JsonNode candidates = direction.path("candidates");
        boolean candidatesShaped = candidates.isArray() && candidates.size() >= 2 && candidates.size() <= 3;
        Set<String> candidateIds = new HashSet<>();
        if (!candidatesShaped) {
            issues.add("visual_direction 的 candidates 应为 2-3 个不同流派的方向（article_visual_direction_invalid）");
        }
        if (candidates.isArray()) {
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < candidates.size(); i++) {
                JsonNode candidate = candidates.get(i);
                String label = "visual_direction 第 " + (i + 1) + " 个候选";
                String card = candidate.path("style_card").asString("").strip();
                candidateIds.add(card);
                if (!textWithin(candidate.path("style_card"), 64) || !styles.ids().contains(card)) {
                    issues.add(label + "的 style_card 未登记：" + card + "（article_visual_direction_style_card_unknown；可用风格卡："
                        + String.join("、", styles.ids()) + "）");
                } else if (!seen.add(card)) {
                    issues.add(label + "与前面候选用了同一风格卡「" + card
                        + "」（article_visual_direction_duplicate）：候选需分属不同流派或明显不同的画法");
                }
                if (!textBetween(candidate.path("direction"), 8, 80)) {
                    issues.add(label + "的 direction 须为 8-80 字（article_visual_direction_invalid）");
                }
                if (!textBetween(candidate.path("reason"), 8, 80)) {
                    issues.add(label + "的 reason 须为 8-80 字（article_visual_direction_reason_missing）");
                }
            }
        }
        String selected = direction.path("selected").asString("").strip();
        if (!textWithin(direction.path("selected"), 64) || !styles.ids().contains(selected)) {
            issues.add("visual_direction 的 selected 必须是可用风格卡库中的一张（article_visual_direction_selected_invalid；可用风格卡："
                + String.join("、", styles.ids()) + "）");
        } else if (!candidateIds.contains(selected)) {
            issues.add("visual_direction 的 selected 必须是候选之一（article_visual_direction_selected_invalid）");
        }
        if (!textBetween(direction.path("reason"), 8, 120)) {
            issues.add("visual_direction 的 reason 须为 8-120 字（article_visual_direction_reason_missing）");
        }
    }

    /**
     * 策划通过后冻结 concept 简报：未写 style_card 的沿用本篇 visual_direction.selected，
     * 模型未给出 seed 时按意图内容取稳定整数；写稿不能改写简报，生成链与溯源只用这份冻结值。
     */
    static void freezeIllustrationBriefs(JsonNode plan) {
        if (!(plan instanceof ObjectNode root)) return;
        JsonNode intents = root.path("image_intents");
        if (!intents.isArray()) return;
        String selectedStyle = root.path("visual_direction").path("selected").asString("").strip();
        for (JsonNode intent : intents) {
            if (!(intent instanceof ObjectNode item)) continue;
            String role = item.path("image_role").asString("").strip().toLowerCase(java.util.Locale.ROOT);
            if (!"concept".equals(role)) continue;
            if (!(item.path("illustration_brief") instanceof ObjectNode brief)) continue;
            if (!brief.has("style_card") && !selectedStyle.isEmpty()) brief.put("style_card", selectedStyle);
            if (brief.path("seed").isIntegralNumber()) continue;
            String key = item.path("section").asInt(0) + "|" + brief.path("anchor").asString("") + "|"
                + brief.path("structure_type").asString("") + "|" + brief.path("metaphor").asString("") + "|"
                + brief.path("elements") + "|" + brief.path("labels") + "|" + item.path("query").asString("");
            brief.put("seed", Integer.toUnsignedLong(key.hashCode()));
        }
    }

    /** cover_brief 字段缺省/归一用的安全兜底：保证任何一次归一后都满足 8-60 字与 2-5 个英文检索词契约。 */
    static final String DEFAULT_COVER_PROMISE = "读者能从这篇报道得到的具体判断";
    static final String DEFAULT_COVER_VISUAL = "news event";
    static final String DEFAULT_COVER_AVOID = "不暗示现场和当事人";

    /**
     * 封面意图是新契约；模型漏写或写坏字段时按契约归一（能保留的合法值原样保留，不能用的用 plan.promise /
     * 首条合法配图检索词兜底），不再把一项可推导的封面提示变成三轮策划修复仍不过的硬失败。
     */
    static void freezeCoverBrief(JsonNode plan) {
        if (!(plan instanceof ObjectNode root)) return;
        JsonNode existing = root.path("cover_brief");
        String rawPromise = existing.path("promise").asString("").strip();
        String rawVisual = existing.path("visual").asString("").strip().toLowerCase(java.util.Locale.ROOT);
        String rawAvoid = existing.path("avoid").asString("").strip();
        String promise = validCoverPromise(rawPromise) ? rawPromise : fallbackCoverPromise(root);
        String visual = validCoverVisual(rawVisual) ? rawVisual : fallbackCoverVisual(root);
        String avoid = validCoverAvoid(rawAvoid) ? rawAvoid : DEFAULT_COVER_AVOID;
        ObjectNode brief = root.putObject("cover_brief");
        brief.put("promise", promise);
        brief.put("visual", visual);
        brief.put("avoid", avoid);
        if (!promise.equals(rawPromise) || !visual.equals(rawVisual) || !avoid.equals(rawAvoid)) {
            log.warn("策划 cover_brief 字段不合规已归一：promise={} visual={} avoid={}", rawPromise, rawVisual, rawAvoid);
        }
    }

    private static boolean validCoverPromise(String value) {
        return value != null && value.length() >= 8 && value.length() <= 60;
    }

    private static boolean validCoverAvoid(String value) {
        return value != null && value.length() >= 8 && value.length() <= 60;
    }

    private static boolean validCoverVisual(String value) {
        if (value == null || !IMAGE_QUERY.matcher(value).matches()) return false;
        int words = value.split("\\s+").length;
        return words >= 2 && words <= 5;
    }

    private static String fallbackCoverPromise(JsonNode plan) {
        String promise = plan.path("promise").asString("").strip();
        if (promise.isEmpty()) return DEFAULT_COVER_PROMISE;
        int length = ArticleQualityGate.codePoints(promise);
        String clipped = length <= 60 ? promise
            : promise.substring(0, promise.offsetByCodePoints(0, 60));
        return validCoverPromise(clipped) ? clipped : DEFAULT_COVER_PROMISE;
    }

    private static String fallbackCoverVisual(JsonNode plan) {
        var intents = plan.path("image_intents");
        if (intents.isArray()) {
            for (JsonNode intent : intents) {
                String query = intent.path("query").asString("").strip().toLowerCase(java.util.Locale.ROOT);
                if (validCoverVisual(query)) return query;
            }
        }
        return DEFAULT_COVER_VISUAL;
    }

    static void collectCoverBrief(JsonNode brief, List<String> issues) {
        if (!brief.isObject()) {
            issues.add("cover_brief 必须是对象");
            return;
        }
        String promise = brief.path("promise").asString("").strip();
        String visual = brief.path("visual").asString("").strip().toLowerCase();
        String avoid = brief.path("avoid").asString("").strip();
        if (!validCoverPromise(promise)) {
            issues.add("cover_brief.promise 长度 " + promise.length() + "，应为 8-60 字");
        }
        if (!validCoverVisual(visual)) {
            issues.add("cover_brief.visual 须为 2-5 个英文/数字检索词：当前「" + clip(visual, 40) + "」");
        }
        if (!validCoverAvoid(avoid)) {
            issues.add("cover_brief.avoid 长度 " + avoid.length() + "，应为 8-60 字");
        }
    }

    private static String clip(String value, int max) {
        return value == null || value.length() <= max ? (value == null ? "" : value) : value.substring(0, max);
    }

    /**
     * 策划案的引号会被写稿沿用：自由文本里出现非原文引语时先在策划闸退掉，
     * 交给定向修复去掉引号，避免写稿照抄后到成稿引语闸才失败。
     */
    static void collectPlanQuotes(JsonNode plan, String source, List<String> issues) {
        for (String field : List.of("reader", "promise", "angle", "stakes", "counter", "ending_question")) {
            collectPlanQuote(plan.path(field).asString(""), field, source, issues);
        }
        var outline = plan.path("outline");
        for (int i = 0; i < outline.size(); i++) {
            collectPlanQuote(outline.get(i).asString(""), "outline 第 " + (i + 1) + " 条", source, issues);
        }
    }

    static void collectPlanQuote(String text, String what, String source, List<String> issues) {
        var matcher = QUOTED.matcher(ArticleQualityGate.normalize(text));
        while (matcher.find()) {
            String phrase = matcher.group(1).strip();
            if (!ArticleQualityGate.containsQuote(source, phrase)) {
                issues.add(what + " 的「" + phrase + "」不是原文逐字原句；转述不要加引号");
            }
        }
    }

    /**
     * 证据卡是策划与写稿之间的事实契约：一段一卡、引文逐字可定位、claim 不得比引文更强。
     * 对齐 STORM 的“先证据后写作”和 SAFE/FActScore 的原子事实核验，避免初稿先写完再反复退稿。
     */
    static void collectEvidenceCards(JsonNode plan, int outlineSize, String source, List<String> issues) {
        var cards = plan.path("evidence_cards");
        if (!cards.isArray() || cards.size() != outlineSize) {
            issues.add("evidence_cards 必须与 outline 一一对应（" + outlineSize + " 张）");
            return;
        }
        for (int i = 0; i < cards.size(); i++) {
            var card = cards.get(i);
            String claim = ArticleQualityGate.normalize(card.path("claim").asString(""));
            String quote = ArticleQualityGate.normalize(card.path("quote").asString(""));
            if (claim.length() < 8 || claim.length() > 80) {
                issues.add("第 " + (i + 1) + " 张证据卡 claim 应为 8-80 字");
            }
            if (quote.length() < 12 || quote.length() > 120 || !ArticleQualityGate.containsQuote(source, quote)) {
                issues.add("第 " + (i + 1) + " 张证据卡 quote 必须从原文逐字连续摘录 12-120 字");
            }
            String stronger = strengthViolation(claim, quote);
            if (stronger != null) {
                issues.add("第 " + (i + 1) + " 张证据卡 claim 用了原文没有的强度词「" + stronger + "」");
            }
        }
    }

    /** 返回 text 中第一个无法在 evidence 找到的绝对化强度词；没有则返回 null。 */
    static String strengthViolation(String text, String evidence) {
        var matcher = CLAIM_STRENGTH.matcher(ArticleQualityGate.normalize(text));
        String normalizedEvidence = ArticleQualityGate.normalize(evidence);
        while (matcher.find()) {
            String token = matcher.group();
            if (!normalizedEvidence.contains(token)) return token;
        }
        return null;
    }

    /** 策划闸一次报全部可修项：修复提示词按条给，模型一轮改完，不靠多轮试错。 */
    static final class PlanIssuesException extends HeronBusinessException {
        @java.io.Serial
        private static final long serialVersionUID = 1L;
        private final List<String> issues;

        PlanIssuesException(List<String> issues) {
            super(409, "article_auto_plan", String.join("；", issues));
            this.issues = List.copyOf(issues);
        }

        List<String> issues() {
            return issues;
        }
    }
}

