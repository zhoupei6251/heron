package org.dromara.heron.article.quality;

import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 图文爆款质量闸：把“能发”与“有人愿意看”分开度量。
 *
 * <p>编辑模型给主观分，本类给可复现的结构分；两边都过线才算通过。这里不判断事实真伪，
 * 事实由 {@link ArticleAutoContent} 的逐段引文核验负责。</p>
 */
public final class ArticleQualityGate {
    /** 结构闸规则版本；阈值或正则变化时递增，防止阶段缓存复用旧审核结论。 */
    static final String VERSION = "article-quality-gate/2026-12-17";
    public static final int THRESHOLD = 78;
    static final int MAX_AI_SMELL = 3;
    static final int MIN_TITLE = 18;
    static final int MAX_TITLE = 30;
    static final int MIN_PARAGRAPHS = 18;
    static final int MAX_PARAGRAPHS = 30;
    static final int MIN_BODY = 2200;
    static final int MAX_BODY = 3000;
    /**
     * 平台段落契约：头条爆款正文段长中位数约 50 字、P90 约 107 字，
     * 140-320 字的长段在手机上会被折叠成一大块，读者扫读时抓不住要点。
     *
     * <p>写稿闸（{@code ArticleDrafter}）与质量闸都读这里，不再各写一份：
     * 两边下限不同会出现「按写作契约合规、被质量闸判零个合规段」的静默错配。
     */
    public static final int MIN_PARAGRAPH = 30;
    public static final int MAX_PARAGRAPH = 200;
    /** 首段目标上限；样本首段中位数约 53 字，120 字已给足信息量。 */
    public static final int LEAD_MAX = 120;
    /** 平台配图节奏：爆款样本配图中位数 9，4-8 张覆盖长篇与短篇。 */
    static final int MIN_IMAGE_PARAGRAPHS = 4;
    static final int MAX_IMAGE_PARAGRAPHS = 8;
    /** 「前两段出现具体的人」放宽到前四段：短段结构下前两段往往只有一两句话。 */
    static final int EARLY_STAKE_PARAGRAPHS = 4;

    private static final List<String> CLICKBAIT = List.of(
        "震惊", "重磅", "炸裂", "必看", "紧急", "出大事", "速看", "疯传", "刷屏", "不转不是");
    private static final List<Pattern> AI_SLOP = List.of(
        Pattern.compile("在当今"),
        Pattern.compile("随着[^。！？\\n]{0,24}(发展|进步|普及|到来|推进)"),
        Pattern.compile("值得注意的是"),
        Pattern.compile("总的来说"),
        Pattern.compile("综上所述"),
        Pattern.compile("不难发现"),
        Pattern.compile("众所周知"),
        Pattern.compile("不得不说"),
        Pattern.compile("让我们一起"),
        Pattern.compile("本文将"),
        Pattern.compile("我们可以看到"),
        Pattern.compile("赋能"),
        Pattern.compile("闭环"),
        Pattern.compile("抓手"),
        Pattern.compile("颠覆"),
        Pattern.compile("革命性"),
        Pattern.compile("前所未有"),
        Pattern.compile("完美地"),
        Pattern.compile("极大地"),
        Pattern.compile("深刻地"),
        // 假对比和伪深度是中文 AI 文案最容易被认出的两种腔调。
        Pattern.compile("不是[^。！？\\n]{1,40}而是"),
        Pattern.compile("你以为[^。！？\\n]{0,30}其实"),
        Pattern.compile("这意味着什么"),
        Pattern.compile("更深一层"),
        Pattern.compile("归根结底"),
        Pattern.compile("说到底"),
        Pattern.compile("家人们"),
        Pattern.compile("懂的都懂"),
        // 读者看不到“原文”：这类编辑内部用语泄漏到正文，是最典型的生产线 AI 味。
        Pattern.compile("原文"));

    /** Pattern 自身没有稳定 hashCode，缓存指纹必须用正则文本，不能跨 JVM 漂移。 */
    private static final String AI_SLOP_FINGERPRINT = String.join("\u0000",
        AI_SLOP.stream().map(Pattern::pattern).toList());

    static final Set<String> STOP_BIGRAMS = Set.of(
        "这个", "那个", "什么", "怎么", "为何", "如何", "一个", "一种", "已经", "可以", "没有",
        "不是", "就是", "还是", "以及", "因为", "所以", "但是", "如果", "我们", "他们", "你们");

    private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?(?:%|％)?");
    private static final Pattern LATIN = Pattern.compile("[A-Za-z][A-Za-z0-9.+\\-]{2,}");

    /** 结构闸指纹：阈值、点击诱饵词和 AI 腔正则都进入阶段缓存键。 */
    public static String fingerprint() {
        return fingerprint(Limits.defaults(), ArticleFormatProfile.GatePolicy.standard());
    }

    /** 格式档案会改段数、字数与闸门策略，指纹必须跟着变，否则缓存会复用旧格式的审核结论。 */
    public static String fingerprint(Limits limits) {
        return fingerprint(limits, ArticleFormatProfile.GatePolicy.standard());
    }

    public static String fingerprint(Limits limits, ArticleFormatProfile.GatePolicy policy) {
        return VERSION + ":" + policy.threshold() + ":" + policy.maxAiSmell() + ":" + MIN_TITLE + "-" + MAX_TITLE
            + ":" + limits.minParagraphs() + "-" + limits.maxParagraphs()
            + ":" + limits.minBody() + "-" + limits.maxBody()
            + ":" + MIN_PARAGRAPH + "-" + MAX_PARAGRAPH
            + ":" + limits.minImages() + "-" + limits.maxImages() + ":" + EARLY_STAKE_PARAGRAPHS
            + ":n" + policy.minNumbers()
            + ":" + policy.hook() + "," + policy.clarity() + "," + policy.specificity() + ","
            + policy.insight() + "," + policy.informationGain() + "," + policy.emotional() + ","
            + policy.readability() + "," + policy.platform() + "," + policy.earlyStake()
            + ":" + CLICKBAIT.hashCode() + ":" + AI_SLOP_FINGERPRINT.hashCode();
    }

    /** 结构闸区间；默认档案等于历史常量，其他格式改段数、正文长度与配图数量。 */
    public record Limits(int minParagraphs, int maxParagraphs, int minBody, int maxBody,
                         int minImages, int maxImages) {
        static Limits defaults() {
            return new Limits(MIN_PARAGRAPHS, MAX_PARAGRAPHS, MIN_BODY, MAX_BODY,
                MIN_IMAGE_PARAGRAPHS, MAX_IMAGE_PARAGRAPHS);
        }
    }

    public Report evaluate(JsonNode article, JsonNode plan, String source, JsonNode review, String candidateTitle) {
        return evaluate(article, plan, source, review, candidateTitle, Limits.defaults(),
            ArticleFormatProfile.GatePolicy.standard());
    }

    public Report evaluate(JsonNode article, JsonNode plan, String source, JsonNode review, String candidateTitle,
                    Limits limits) {
        return evaluate(article, plan, source, review, candidateTitle, limits,
            ArticleFormatProfile.GatePolicy.standard());
    }

    public Report evaluate(JsonNode article, JsonNode plan, String source, JsonNode review, String candidateTitle,
                    Limits limits, ArticleFormatProfile.GatePolicy policy) {
        List<Check> checks = new ArrayList<>();
        List<String> hard = new ArrayList<>();

        String title = text(article.path("title"));
        int titleLength = codePoints(title);
        boolean titleLengthHard = titleLength < 12 || titleLength > MAX_TITLE;
        checks.add(new Check("title_length", 10, titleLength >= MIN_TITLE && titleLength <= MAX_TITLE ? 1
            : titleLength >= 16 && titleLength <= 32 ? 0.5 : 0, titleLengthHard,
            "标题 " + titleLength + " 字，目标 " + MIN_TITLE + "-" + MAX_TITLE + " 字"));
        if (titleLengthHard) hard.add("标题长度不在可发布范围");

        String hit = CLICKBAIT.stream().filter(title::contains).findFirst().orElse("");
        checks.add(new Check("title_no_clickbait", 8, hit.isEmpty() ? 1 : 0, !hit.isEmpty(),
            hit.isEmpty() ? "标题无标题党词" : "标题含标题党词：" + hit));
        if (!hit.isEmpty()) hard.add("标题含标题党词");

        var paragraphs = article.path("paragraphs");
        int count = paragraphs.size();
        boolean countHard = count < limits.minParagraphs() || count > limits.maxParagraphs();
        checks.add(new Check("paragraph_count", 8, countHard ? 0 : 1, countHard,
            "正文 " + count + " 段，目标 " + limits.minParagraphs() + "-" + limits.maxParagraphs() + " 段"));
        if (countHard) hard.add("正文段数不在 " + limits.minParagraphs() + "-" + limits.maxParagraphs() + " 段");

        int bodyLength = 0;
        int inRange = 0;
        int leadLength = 0;
        for (int i = 0; i < count; i++) {
            String text = text(paragraphs.get(i).path("text"));
            int length = codePoints(text);
            if (i == 0) leadLength = length;
            bodyLength += length;
            if (length >= MIN_PARAGRAPH && length <= MAX_PARAGRAPH) inRange++;
        }
        double paragraphValue = count == 0 ? 0 : (double) inRange / count;
        boolean paragraphHard = count > 0 && inRange == 0;
        checks.add(new Check("paragraph_length", 8, paragraphValue, paragraphHard,
            "段长合规 " + inRange + "/" + count + "，目标 " + MIN_PARAGRAPH + "-" + MAX_PARAGRAPH + " 字"));
        if (paragraphHard) hard.add("没有一段落在合规段长区间");

        boolean bodyHard = bodyLength < limits.minBody() || bodyLength > limits.maxBody();
        checks.add(new Check("body_length", 8, bodyHard ? 0 : 1, bodyHard,
            "正文 " + bodyLength + " 字，要求 " + limits.minBody() + "-" + limits.maxBody() + " 字"));
        if (bodyHard) hard.add("正文不在 " + limits.minBody() + "-" + limits.maxBody() + " 字");

        // 头条爆款首段中位数约 53 字；首段超过 120 字就失去“一条开头换点进来”的作用。
        checks.add(new Check("lead_length", 7, leadLength <= LEAD_MAX ? 1 : leadLength <= LEAD_MAX + 40 ? 0.6 : 0,
            leadLength > MAX_PARAGRAPH, "首段 " + leadLength + " 字，目标不超过 " + LEAD_MAX + " 字"));

        String body = body(article);
        boolean readerStake = body.contains("你") || body.contains("您");
        checks.add(new Check("reader_stake", 5, readerStake ? 1 : 0, false,
            readerStake ? "正文写到了读者自己的处境" : "正文没有一处写到读者自己（你/您），利害关系没有落到人身上"));
        String head = "";
        for (int i = 0; i < Math.min(EARLY_STAKE_PARAGRAPHS, count); i++) {
            head += text(paragraphs.get(i).path("text"));
        }
        boolean earlyStake = List.of("你", "您", "车主", "用户", "司机", "读者", "乘客", "家长")
            .stream().anyMatch(head::contains);
        checks.add(new Check("early_stake", policy.earlyStake(), earlyStake ? 1 : 0, false,
            earlyStake ? "前四段写到了具体的人" : "前四段没有具体的人，读者利害出现太晚"));
        List<Integer> sentences = sentenceLengths(body);
        double avg = sentences.stream().mapToInt(Integer::intValue).average().orElse(0);
        int max = sentences.stream().mapToInt(Integer::intValue).max().orElse(0);
        double sentenceValue = avg <= 30 && max <= 55 ? 1 : avg <= 34 && max <= 65 ? 0.6 : 0;
        checks.add(new Check("sentence_length", 8, sentenceValue, false,
            "平均句长 " + Math.round(avg) + " 字，最长 " + max + " 字"));

        // 数字达标线随格式冻结：默认 2 个（满分 4 个）不变；知识/指南类置 0，没有数字也不扣到修复线以下，
        // 不再把「补数字」塞进修复提示逼模型凑数。
        int numbers = count(NUMBER, body);
        int minNumbers = policy.minNumbers();
        double numberValue = minNumbers == 0 ? Math.min(1, 0.6 + numbers / 4.0) : Math.min(1, numbers / (2.0 * minNumbers));
        checks.add(new Check("concrete_numbers", 10, numberValue, numbers < minNumbers,
            "正文含 " + numbers + " 处数字/比例" + (minNumbers == 0 ? "（本格式不设下限）" : "，下限 " + minNumbers)));

        int slop = aiSlop(body);
        double slopValue = Math.max(0, 1 - slop / 5.0);
        checks.add(new Check("ai_slop", 10, slopValue, slop > MAX_AI_SMELL,
            "AI 腔/空话命中 " + slop + " 处"));

        String lead = count == 0 ? "" : text(paragraphs.get(0).path("text"));
        boolean opening = hasOpeningSignal(lead);
        checks.add(new Check("opening_signal", 8, opening ? 1 : 0, false,
            opening ? "首段有具体信息或反差" : "首段缺少数字、反差或具体主体"));

        String ending = count == 0 ? "" : text(paragraphs.get(count - 1).path("text"));
        boolean payoff = ending.contains("？") || ending.contains("?")
            || List.of("可以", "建议", "不妨", "意味着", "接下来", "对", "值得", "如果").stream().anyMatch(ending::contains);
        checks.add(new Check("ending_payoff", 6, payoff ? 1 : 0.5, false,
            payoff ? "结尾有收束或下一步" : "结尾缺少收束或可执行提醒"));

        int overlap = titleBodyOverlap(title, body);
        checks.add(new Check("title_body_overlap", 7, Math.min(1, overlap / 3.0), false,
            "标题关键词在正文出现 " + overlap + " 个"));

        int imageParagraphs = 0;
        int firstImage = 999;
        int lastImage = -99;
        int maxGap = 0;
        for (int i = 0; i < count; i++) {
            var image = paragraphs.get(i).path("image");
            if (image.isObject() && image.has("asset_id")) {
                imageParagraphs++;
                if (i + 1 < firstImage) firstImage = i + 1;
                if (lastImage > 0) maxGap = Math.max(maxGap, (i + 1) - lastImage);
                lastImage = i + 1;
            }
        }
        boolean imageRange = imageParagraphs >= limits.minImages() && imageParagraphs <= limits.maxImages();
        double imageValue = imageRange ? 1 : imageParagraphs == limits.minImages() - 1 ? 0.5 : 0;
        // 多段短段结构下，首图位置和图片间隔都会按段数放大，阈值不能写死。
        int allowedGap = Math.max(3, count / 3);
        if (imageRange && firstImage > 4) imageValue -= 0.3;
        if (imageRange && maxGap > allowedGap) imageValue -= 0.3;
        checks.add(new Check("image_rhythm", 6, Math.max(0, imageValue), !imageRange,
            "配图 " + imageParagraphs + " 处，首图第 " + (firstImage == 999 ? "-" : firstImage) + " 段，最大间隔 " + maxGap));
        if (!imageRange) hard.add("配图意图不是 " + limits.minImages() + "-" + limits.maxImages() + " 处");

        boolean repeated = repeatedPhrase(body);
        checks.add(new Check("repetition", 5, repeated ? 0 : 1, false,
            repeated ? "正文有重复的 16 字片段" : "正文无明显重复片段"));

        int quoteCount = review.path("paragraph_quotes").isArray() ? review.path("paragraph_quotes").size() : 0;
        int cardCount = plan.path("evidence_cards").isArray() ? plan.path("evidence_cards").size() : 0;
        // 逐段引文与逐卡引文都合法：短段结构下一张卡可能展开多段。
        boolean quoteShape = !review.path("title_quote").asString("").isBlank()
            && (quoteCount == count || (cardCount > 0 && quoteCount == cardCount));
        checks.add(new Check("quote_shape", 8, quoteShape ? 1 : 0, !quoteShape,
            quoteShape ? "逐段引文齐全" : "逐段引文缺失或数量不匹配"));
        if (!quoteShape) hard.add("事实核验引文结构不完整");

        double totalWeight = checks.stream().mapToInt(Check::weight).sum();
        double weighted = checks.stream().mapToDouble(c -> c.weight() * c.value()).sum();
        int deterministic = (int) Math.round(weighted / totalWeight * 100);

        JsonNode quality = review.path("quality");
        int hook = score(quality, "hook");
        int clarity = score(quality, "clarity");
        int specificity = score(quality, "specificity");
        int insight = score(quality, "insight");
        // 信息增量单独成维：结构、清晰度都合格但没比同题报道多讲东西的稿子，在这里扣分。
        // 旧审稿输出与旧存档没有这一维，按 insight 计，不把缺字段当成 0 分。
        int informationGain = quality.has("information_gain") ? score(quality, "information_gain") : insight;
        int emotional = score(quality, "emotional_pull");
        int readability = score(quality, "readability");
        int platform = score(quality, "platform_fit");
        int aiSmell = score(quality, "ai_smell");
        int editorialRaw = hook * policy.hook() + clarity * policy.clarity() + specificity * policy.specificity()
            + insight * policy.insight() + informationGain * policy.informationGain()
            + emotional * policy.emotional() + readability * policy.readability()
            + platform * policy.platform();
        // AI 味由 >4 的硬闸兜底，不再在编辑分里重复扣分，避免同一问题双重惩罚。
        int editorial = Math.max(0, Math.min(100, editorialRaw / 10));

        List<String> mustFix = new ArrayList<>();
        List<String> advisory = new ArrayList<>();
        var fixes = quality.path("must_fix");
        if (fixes.isArray()) {
            for (var fix : fixes) {
                String value = fix.isString() ? fix.asString() : fix.toString();
                if (value.isBlank()) continue;
                if (!blockingFix(value)) {
                    advisory.add(value.length() > 160 ? value.substring(0, 160) : value);
                    continue;
                }
                mustFix.add(value.length() > 160 ? value.substring(0, 160) : value);
                if (mustFix.size() >= 5) break;
            }
        }
        if (!quality.isObject() || quality.size() == 0) mustFix.add("缺少编辑质量评分，无法判断是否值得发");
        // 编辑给出的“只改一句”升级建议不阻断发布，但进入修复提示，失败时供定向修复使用。
        String upgrade = quality.path("one_line_upgrade").asString("").strip();
        if (!upgrade.isBlank()) advisory.add(upgrade.length() > 160 ? upgrade.substring(0, 160) : upgrade);

        List<String> hints = new ArrayList<>();
        for (Check check : checks) {
            // 权重为 0 的检查属于别的格式的风格要求，不能进入修复提示逼本格式凑风格。
            if (check.weight() > 0 && check.value() < 0.6) hints.add(check.detail());
        }
        for (String item : mustFix) if (!hints.contains(item)) hints.add(item);
        for (String item : advisory) if (!hints.contains(item)) hints.add(item);
        if (hints.size() > 6) hints = new ArrayList<>(hints.subList(0, 6));

        boolean factPass = review.path("pass").asBoolean(false);
        boolean pass = hard.isEmpty() && mustFix.isEmpty()
            && deterministic >= policy.threshold() && editorial >= policy.threshold()
            && aiSmell <= policy.maxAiSmell() && factPass;
        String grade = (deterministic + editorial) / 2 >= 85 ? "A" : (deterministic + editorial) / 2 >= 75 ? "B" : "C";
        int combined = (int) Math.round((deterministic + editorial) / 2.0);
        String summary = "综合 " + combined + "（结构 " + deterministic + " / 编辑 " + editorial + "），"
            + (pass ? "过线" : "未过线") + (factPass ? "" : "，事实未过");

        Map<String, Integer> dimensions = new LinkedHashMap<>();
        dimensions.put("hook", hook);
        dimensions.put("clarity", clarity);
        dimensions.put("specificity", specificity);
        dimensions.put("insight", insight);
        dimensions.put("information_gain", informationGain);
        dimensions.put("emotional_pull", emotional);
        dimensions.put("readability", readability);
        dimensions.put("platform_fit", platform);
        dimensions.put("ai_smell", aiSmell);

        List<Issue> issues = issues(hard, mustFix, advisory, hints, checks, deterministic, editorial, policy,
            deterministic >= policy.threshold() && editorial >= policy.threshold(), factPass, quality);
        return new Report(deterministic, editorial, combined, grade, pass && factPass,
            List.copyOf(checks), List.copyOf(hard), List.copyOf(mustFix), List.copyOf(hints),
            dimensions, summary, List.copyOf(issues));
    }

    /**
     * 结构化问题清单：每条问题带严重度、问题域、定位、修复目标、是否需补研究、是否阻断发布。
     *
     * <p>硬门（无据、事实冲突、结构/平台契约、授权/文件）标 {@link Severity#BLOCKER} 且阻断发布；
     * 软门（标题吸引力、开头不抓人、单段表达、重复、视觉构图、信息图清晰度）标
     * {@link Severity#MINOR}/{@link Severity#MAJOR}、不阻断发布，进入修复提示或带警告状态。
     */
    private static List<Issue> issues(List<String> hard, List<String> mustFix, List<String> advisory,
                                      List<String> hints, List<Check> checks, int deterministic, int editorial,
                                      ArticleFormatProfile.GatePolicy policy, boolean thresholdsPass,
                                      boolean factPass, JsonNode quality) {
        List<Issue> issues = new ArrayList<>();
        int sequence = 1;
        for (String item : hard) {
            Type type = classifyIssueType(item);
            issues.add(new Issue("G" + sequence++, Severity.BLOCKER, type, locateIssue(item), trim(item),
                repairGoal(type), type == Type.FACT_EVIDENCE && needsResearch(item), true));
        }
        for (String item : mustFix) {
            Type type = classifyIssueType(item);
            issues.add(new Issue("G" + sequence++, Severity.BLOCKER, type, locateIssue(item), trim(item),
                repairGoal(type), type == Type.FACT_EVIDENCE && needsResearch(item), true));
        }
        if (deterministic < policy.threshold()) {
            // 分数未达自动发布线是软门：事实与硬门通过时冻结候选进入人工复核，不把整篇稿子判死。
            issues.add(new Issue("G" + sequence++, Severity.MAJOR, Type.STRUCTURE, "article",
                "结构分 " + deterministic + " 低于本格式通过线 " + policy.threshold(),
                "按修复提示补齐结构短板后局部复审", false, false));
        }
        if (editorial < policy.threshold()) {
            issues.add(new Issue("G" + sequence++, Severity.MAJOR, Type.EDITORIAL, "article",
                "编辑分 " + editorial + " 低于本格式通过线 " + policy.threshold(),
                "按编辑建议做有限局部修订后复审，禁止整篇重写", false, false));
        }
        if (!factPass) {
            issues.add(new Issue("G" + sequence++, Severity.BLOCKER, Type.FACT_EVIDENCE, "article",
                "事实审核未通过或缺少逐段引文", "补齐可逐字定位的证据或按审核意见定向修订", true, true));
        }
        for (Check check : checks) {
            if (check.weight() > 0 && check.value() < 0.6 && !covered(issues, check.detail())) {
                Type type = checkType(check.id());
                boolean soft = type == Type.EDITORIAL || type == Type.READABILITY || type == Type.VISUAL;
                issues.add(new Issue("G" + sequence++, soft ? Severity.MINOR : Severity.MAJOR, type,
                    locateCheck(check.id()), trim(check.detail()), repairGoal(type), false, !soft));
            }
        }
        for (String item : advisory) {
            if (!covered(issues, item)) {
                Type type = classifyIssueType(item);
                issues.add(new Issue("G" + sequence++, Severity.MINOR, type, locateIssue(item), trim(item),
                    repairGoal(type), false, false));
            }
        }
        for (String item : hints) {
            if (!covered(issues, item)) {
                Type type = classifyIssueType(item);
                issues.add(new Issue("G" + sequence++, Severity.MINOR, type, locateIssue(item), trim(item),
                    repairGoal(type), false, false));
            }
        }
        return issues;
    }

    private static boolean covered(List<Issue> issues, String detail) {
        return issues.stream().anyMatch(issue -> issue.detail().equals(trim(detail)));
    }

    private static String trim(String value) {
        return value == null ? "" : value.length() > 160 ? value.substring(0, 160) : value;
    }

    /** 问题域按文本关键词判定：事实/证据、结构、平台格式、视觉、编辑、阅读体验。 */
    static Type classifyIssueType(String detail) {
        String text = detail == null ? "" : detail;
        if (List.of("原文", "无依据", "事实", "引文", "编造", "不实", "数字错误", "日期错误", "证据",
            "无法在原文", "写宽", "全称判断", "与原文不符").stream().anyMatch(text::contains)) {
            return Type.FACT_EVIDENCE;
        }
        if (List.of("配图", "封面", "图片", "图注", "视觉", "素材").stream().anyMatch(text::contains)) {
            return Type.VISUAL;
        }
        if (List.of("标题党", "标题长度", "标题 ", "平台", "敏感词").stream().anyMatch(text::contains)) {
            return Type.PLATFORM_FORMAT;
        }
        if (List.of("AI 腔", "空话", "重复", "废话", "同义", "语气", "表达").stream().anyMatch(text::contains)) {
            return Type.EDITORIAL;
        }
        if (List.of("句长", "段长", "段落", "可读", "阅读", "节奏").stream().anyMatch(text::contains)) {
            return Type.READABILITY;
        }
        return Type.STRUCTURE;
    }

    private static boolean needsResearch(String detail) {
        return detail != null && List.of("无依据", "原文没有", "无法在原文", "证据不足", "编造", "补研究")
            .stream().anyMatch(detail::contains);
    }

    private static String locateIssue(String detail) {
        Matcher matcher = Pattern.compile("第\\s*(\\d{1,2})\\s*段").matcher(detail == null ? "" : detail);
        if (matcher.find()) return "paragraph:" + matcher.group(1);
        if (detail != null && detail.contains("标题")) return "title";
        if (detail != null && List.of("配图", "封面", "图片", "图注").stream().anyMatch(detail::contains)) {
            return "visual";
        }
        return "article";
    }

    private static String locateCheck(String checkId) {
        return switch (checkId) {
            case "title_length", "title_no_clickbait", "title_body_overlap", "opening_signal" -> "title";
            case "image_rhythm" -> "visual";
            case "lead_length", "early_stake", "ending_payoff", "sentence_length", "paragraph_length",
                 "paragraph_count", "body_length", "repetition" -> "paragraphs";
            default -> "article";
        };
    }

    private static Type checkType(String checkId) {
        return switch (checkId) {
            case "quote_shape" -> Type.FACT_EVIDENCE;
            case "image_rhythm" -> Type.VISUAL;
            case "title_length", "title_no_clickbait", "paragraph_count", "body_length" -> Type.PLATFORM_FORMAT;
            case "ai_slop", "reader_stake", "concrete_numbers", "title_body_overlap", "opening_signal",
                 "ending_payoff" -> Type.EDITORIAL;
            case "lead_length", "sentence_length", "paragraph_length", "early_stake", "repetition" -> Type.READABILITY;
            default -> Type.STRUCTURE;
        };
    }

    private static String repairGoal(Type type) {
        return switch (type) {
            case FACT_EVIDENCE -> "按冻结证据修正/删去无据断言，必要时补充研究";
            case STRUCTURE -> "补齐结构、段数与篇幅契约";
            case PLATFORM_FORMAT -> "满足平台标题与格式契约";
            case VISUAL -> "调整配图槽位、封面或图注";
            case EDITORIAL -> "只改问题段落，提升信息密度与表达";
            case READABILITY -> "按段拆句或调整节奏，保持其余段落不动";
        };
    }

    private static boolean hasOpeningSignal(String lead) {
        String head = lead.length() > 100 ? lead.substring(0, 100) : lead;
        return NUMBER.matcher(head).find() || LATIN.matcher(head).find()
            || List.of("但", "却", "反而", "不是", "而是", "然而", "结果", "直到", "仅", "只",
                "到了", "发现", "排到", "显示", "停在", "占", "卡在", "等了").stream().anyMatch(head::contains)
            || head.contains("“");
    }

    private static int aiSlop(String body) {
        int count = 0;
        for (Pattern pattern : AI_SLOP) {
            Matcher matcher = pattern.matcher(body);
            while (matcher.find()) count++;
        }
        return count;
    }

    private static int titleBodyOverlap(String title, String body) {
        Set<String> bigrams = new LinkedHashSet<>();
        String clean = title.replaceAll("[^\\p{IsHan}A-Za-z0-9]", "");
        for (int i = 0; i + 1 < clean.length(); i++) {
            String gram = clean.substring(i, i + 2);
            if (!STOP_BIGRAMS.contains(gram)) bigrams.add(gram);
        }
        int hits = 0;
        for (String gram : bigrams) if (body.contains(gram)) hits++;
        return hits;
    }

    /** 只认跨段重复的 16 字片段：同一事实在不同位置解释不同角度是合法的；同段内重复不算复述。 */
    private static boolean repeatedPhrase(String body) {
        String[] paragraphs = body.split("\n");
        Map<String, Integer> firstParagraph = new java.util.HashMap<>();
        for (int p = 0; p < paragraphs.length; p++) {
            String clean = paragraphs[p].replaceAll("\\s+", "");
            Set<String> local = new java.util.HashSet<>();
            for (int i = 0; i + 16 <= clean.length(); i++) {
                String window = clean.substring(i, i + 16);
                if (!local.add(window)) continue;
                Integer before = firstParagraph.putIfAbsent(window, p);
                if (before != null && before != p) return true;
            }
        }
        return false;
    }

    /** 句长分布；修订侧用同一份切分判断哪些段落需要拆短句。 */
    public static List<Integer> sentenceLengths(String body) {
        List<Integer> lengths = new ArrayList<>();
        for (String part : body.split("[。！？!?；;]")) {
            String value = part.trim();
            if (!value.isEmpty()) lengths.add(codePoints(value));
        }
        return lengths;
    }

    private static int count(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        int count = 0;
        while (matcher.find()) count++;
        return count;
    }

    private static int score(JsonNode quality, String field) {
        int value = quality.path(field).asInt(-1);
        return value < 0 ? 0 : Math.min(10, value);
    }

    private static String body(JsonNode article) {
        StringBuilder body = new StringBuilder();
        for (var paragraph : article.path("paragraphs")) body.append(text(paragraph.path("text"))).append('\n');
        return body.toString();
    }

    private static String text(JsonNode node) {
        return node == null || node.isNull() ? "" : node.asString("");
    }

    public static int codePoints(String value) {
        return value == null ? 0 : value.codePointCount(0, value.length());
    }

    public static String normalize(String value) {
        return value == null ? "" : value.replace('\u00a0', ' ').replaceAll("\\s+", " ").trim();
    }

    /** 原文与模型引文只比较文字；HTML 抽取产生的空格、换行不构成事实差异。 */
    public static boolean containsQuote(String source, String quote) {
        return normalizeForMatch(source).contains(normalizeForMatch(quote));
    }

    /** 引文可以是一段连续原文，也可以由多句各自可核验的原文组成；逐句仍须逐字有据。 */
    public static boolean supportsQuote(String source, String quote) {
        if (containsQuote(source, quote)) return true;
        int checked = 0;
        for (String part : quote.split("[。！？!?；;]")) {
            String sentence = part.trim();
            if (sentence.length() < 6) continue;
            if (!containsQuote(source, sentence)) return false;
            checked++;
        }
        return checked > 0;
    }

    /**
     * 只有会改变事实判断、可能造成误导或平台风险的条目才阻断发布。
     * 断句、重复、补一句背景之类的润色建议进入 repairHints，不阻断。
     */
    private static boolean blockingFix(String value) {
        return List.of("原文没有", "无依据", "与原文不符", "事实错误", "编造", "不实",
                "数字错误", "日期错误", "引文", "无法在原文", "写宽", "全称判断").stream()
            .anyMatch(value::contains);
    }

    private static String normalizeForMatch(String value) {
        return value == null ? "" : value.replace('\u00a0', ' ').replaceAll("\\s+", "");
    }

    public record Check(String id, int weight, double value, boolean hard, String detail) { }

    /** 问题严重度：BLOCKER 阻断发布；MAJOR 需局部修订；MINOR 进入带警告通过或人工复核。 */
    public enum Severity { BLOCKER, MAJOR, MINOR }

    /** 问题域：事实证据、结构、平台格式、视觉、编辑、阅读体验；不同域走不同修复与终态策略。 */
    public enum Type { FACT_EVIDENCE, STRUCTURE, PLATFORM_FORMAT, VISUAL, EDITORIAL, READABILITY }

    /**
     * 一条结构化审核问题。
     *
     * @param issueId       本次审核内稳定编号（G1、G2…）
     * @param severity      严重度
     * @param type          问题域
     * @param location      定位：title / paragraph:N / paragraphs / visual / article
     * @param detail        问题原文（截断到 160 字）
     * @param repairGoal    修复目标
     * @param needsResearch 是否需要补充研究（证据不足类）
     * @param blocksPublish 是否阻断发布
     */
    public record Issue(String issueId, Severity severity, Type type, String location, String detail,
                        String repairGoal, boolean needsResearch, boolean blocksPublish) {
        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("issueId", issueId);
            map.put("severity", severity.name());
            map.put("type", type.name());
            map.put("location", location);
            map.put("detail", detail);
            map.put("repairGoal", repairGoal);
            map.put("needsResearch", needsResearch);
            map.put("blocksPublish", blocksPublish);
            return map;
        }
    }

    public record Report(int deterministicScore, int editorialScore, int combinedScore, String grade, boolean pass,
                  List<Check> checks, List<String> hardViolations, List<String> mustFix,
                  List<String> repairHints, Map<String, Integer> dimensions, String summary,
                  List<Issue> issues) {
        /** 兼容未接结构化问题清单的调用方。 */
        public Report(int deterministicScore, int editorialScore, int combinedScore, String grade, boolean pass,
                      List<Check> checks, List<String> hardViolations, List<String> mustFix,
                      List<String> repairHints, Map<String, Integer> dimensions, String summary) {
            this(deterministicScore, editorialScore, combinedScore, grade, pass, checks, hardViolations,
                mustFix, repairHints, dimensions, summary, List.of());
        }

        public List<Issue> blockingIssues() {
            return issues.stream().filter(Issue::blocksPublish).toList();
        }

        public List<Issue> warningIssues() {
            return issues.stream().filter(issue -> !issue.blocksPublish()).toList();
        }
    }
}
