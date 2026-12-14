package org.dromara.heron.article.pipeline;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.dromara.common.core.utils.StringUtils;
import org.dromara.heron.article.claim.ArticleClaimGate;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.quality.ArticleQualityGate;
import org.dromara.heron.config.properties.ArticleClaimProperties;
import org.dromara.heron.domain.AccountProfileSnapshot;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.intake.research.ArticleResearchBrief;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.dromara.heron.article.pipeline.ArticleAutoContent.PlanStage;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.CLAIM_STRENGTH;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.IMAGE_QUERY;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.MAX_IMAGE_PARAGRAPHS;
import static org.dromara.heron.article.pipeline.ArticleAutoContent.MIN_IMAGE_PARAGRAPHS;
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

    private final ArticleModelCall model;
    private final ArticleClaimProperties v2Policy;

    ArticlePlanner(ArticleModelCall model, ArticleClaimProperties v2Policy) {
        this.model = model;
        this.v2Policy = v2Policy;
    }

    /** 策划同时消费多来源研究简报：确认事实、冲突与推断只作为编辑依据，不替代原语料。 */
    PlanStage planStage(String title, String source, String researchBrief, String account,
                        AccountProfileSnapshot frozenProfile, ArticleFormatProfile format) {
        if (!model.approvedModel()) throw denied("article_auto_model", "自动图文须使用批准的写作模型");
        ArticleFormatProfile effectiveFormat = format == null ? ArticleFormatProfile.standard() : format;
        String modelSource = sourceForModel(source, v2Policy);
        String planSystem = frozenProfile != null ? profileAware(PLAN_SYSTEM, frozenProfile) : PLAN_SYSTEM;
        planSystem = formatAware(planSystem, effectiveFormat);
        JsonNode plan = model.call(planSystem, planInput(title, modelSource, researchBrief, frozenProfile, effectiveFormat));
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
        JsonNode node = model.call(RESEARCH_BRIEF_SYSTEM, JSON.writeValueAsString(Map.of(
            "source_count", sourceCount, "corpus", modelCorpus)));
        return ArticleResearchBrief.from(node, sourceCount).toJson();
    }

    /** 策划案只修可修的引文/标题问题；题材不被看好时直接退稿，不硬拗。 */
    JsonNode ensurePlan(JsonNode plan, String source, ArticleFormatProfile format, AccountProfileSnapshot profile) {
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
                JsonNode repaired = model.call(repairSystem, JSON.writeValueAsString(Map.of(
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

    /** 模型上下文窗口策略；只影响提示词，不影响 Claim 和审计用的完整正文。 */
    static String sourceForModel(String source, ArticleClaimProperties v2Policy) {
        int max = v2Policy == null ? 14000 : Math.max(4000, v2Policy.getMaxModelSourceChars());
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

    static ArticleClaimGate.Options v2Options(ArticleFormatProfile format, ArticleClaimProperties v2Policy) {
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
    static void freezeCoverBrief(JsonNode plan) {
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

    static void validateCoverBrief(JsonNode brief) {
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
    static void validatePlanQuotes(JsonNode plan, String source) {
        for (String field : List.of("reader", "promise", "angle", "stakes", "counter", "ending_question")) {
            checkPlanQuote(plan.path(field).asString(""), field, source);
        }
        var outline = plan.path("outline");
        for (int i = 0; i < outline.size(); i++) {
            checkPlanQuote(outline.get(i).asString(""), "outline 第 " + (i + 1) + " 条", source);
        }
    }

    static void checkPlanQuote(String text, String what, String source) {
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
    static void validateEvidenceCards(JsonNode plan, int outlineSize, String source) {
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
    static String strengthViolation(String text, String evidence) {
        var matcher = CLAIM_STRENGTH.matcher(ArticleQualityGate.normalize(text));
        String normalizedEvidence = ArticleQualityGate.normalize(evidence);
        while (matcher.find()) {
            String token = matcher.group();
            if (!normalizedEvidence.contains(token)) return token;
        }
        return null;
    }
}

