package org.dromara.heron.article.claim;

import org.dromara.heron.article.quality.ArticleQualityGate;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 证据门禁：结构、篇幅、Claim、视觉和明显的模板腔。
 *
 * <p>门禁只输出可复现的检查结果；编辑质量分、传播预测和人工判断不在这里冒充事实。
 */
public final class ArticleClaimGate {

    private static final List<String> CLICKBAIT = List.of(
        "震惊", "重磅", "炸裂", "必看", "紧急", "出大事", "速看", "疯传", "刷屏", "不转不是");
    private static final List<Pattern> AI_SLOP = List.of(
        Pattern.compile("在当今"), Pattern.compile("值得注意的是"), Pattern.compile("总的来说"),
        Pattern.compile("综上所述"), Pattern.compile("不难发现"), Pattern.compile("众所周知"),
        Pattern.compile("不得不说"), Pattern.compile("让我们一起"), Pattern.compile("本文将"),
        Pattern.compile("我们可以看到"), Pattern.compile("赋能"), Pattern.compile("抓手"),
        Pattern.compile("颠覆"), Pattern.compile("革命性"), Pattern.compile("前所未有"),
        // playbook「AI 味黑名单」：自问自答、伪深度路标、模糊权威、假对比。
        Pattern.compile("这意味着"), Pattern.compile("更深一层"), Pattern.compile("归根结底"),
        Pattern.compile("说到底"), Pattern.compile("专家指出"), Pattern.compile("研究表明"),
        Pattern.compile("很多人说"), Pattern.compile("业内人士"), Pattern.compile("毋庸置疑"),
        Pattern.compile("不是[^。！？；\\n]{1,20}而是"), Pattern.compile("你以为[^。！？；\\n]{1,20}其实"));
    /** 与策划提示词和 ArticleAutoContent 的骨架白名单保持一致；少一种会让合法策划在证据门禁恒定失败。 */
    private static final Set<String> SKELETONS = Set.of(
        "热点解读", "对比拆解", "清单指南", "痛点解法", "反差悬念", "机制解释", "冲突推进", "判断分析");
    private static final Set<String> TOPICS = Set.of("technology", "life", "knowledge");
    private static final int MAX_AI_SLOP = 2;

    public Report evaluate(ArticleDocument document, EvidenceSnapshot snapshot, ClaimLedger ledger,
                           JsonNode plan) {
        return evaluate(document, snapshot, ledger, plan, Options.defaults());
    }

    public Report evaluate(ArticleDocument document, EvidenceSnapshot snapshot, ClaimLedger ledger,
                           JsonNode plan, Options options) {
        List<Check> checks = new ArrayList<>();
        List<String> issues = new ArrayList<>();

        String title = document.title();
        int titleLength = title.codePointCount(0, title.length());
        check(checks, issues, "title_length",
            titleLength >= options.minTitleChars() && titleLength <= options.maxTitleChars(),
            "标题 " + titleLength + " 字，要求 " + options.minTitleChars() + "-" + options.maxTitleChars());
        String clickbait = CLICKBAIT.stream().filter(title::contains).findFirst().orElse("");
        check(checks, issues, "title_no_clickbait", clickbait.isEmpty(),
            clickbait.isEmpty() ? "标题无标题党词" : "标题含标题党词：" + clickbait);

        // playbook：标题前 16 字应出现主体或数字。只作为可观测信号，不单独卡死整篇。
        boolean leadConcrete = leadIsConcrete(title);
        checks.add(new Check("title_lead_concrete", leadConcrete,
            leadConcrete ? "标题前 16 字含数字或英文主体" : "标题前 16 字未出现数字或英文主体（启发式，仅观测）"));

        List<ArticleDocument.ArticleBlock> body = document.bodyBlocks();
        int bodyLength = body.stream().mapToInt(b -> b.text().codePointCount(0, b.text().length())).sum();
        check(checks, issues, "body_length",
            bodyLength >= options.minBodyChars() && bodyLength <= options.maxBodyChars(),
            "正文 " + bodyLength + " 字，要求 " + options.minBodyChars() + "-" + options.maxBodyChars());
        check(checks, issues, "body_blocks", body.size() >= options.minParagraphs() && body.size() <= options.maxParagraphs(),
            "正文 " + body.size() + " 段，要求 " + options.minParagraphs() + "-" + options.maxParagraphs() + " 段");
        for (int i = 0; i < body.size(); i++) {
            int length = body.get(i).text().codePointCount(0, body.get(i).text().length());
            // 段长口径与写稿闸、质量闸同源，不再在这里另写一份。
            if (length < ArticleQualityGate.MIN_PARAGRAPH || length > ArticleQualityGate.MAX_PARAGRAPH) {
                issues.add("第 " + (i + 1) + " 段长度 " + length + " 字，超出 "
                    + ArticleQualityGate.MIN_PARAGRAPH + "-" + ArticleQualityGate.MAX_PARAGRAPH);
            }
        }

        List<SlopHit> slopHits = new ArrayList<>();
        for (int i = 0; i < body.size(); i++) {
            String text = body.get(i).text();
            for (Pattern pattern : AI_SLOP) {
                Matcher matcher = pattern.matcher(text);
                while (matcher.find()) {
                    slopHits.add(new SlopHit(i + 1, matcher.group(), pattern.pattern()));
                }
            }
        }
        int slop = slopHits.size();
        check(checks, issues, "ai_slop", slop <= MAX_AI_SLOP, "模板腔/空话命中 " + slop + " 处，上限 " + MAX_AI_SLOP);

        if (snapshot.normalizedText().codePointCount(0, snapshot.normalizedText().length()) < options.minSourceChars()) {
            issues.add("原文少于 " + options.minSourceChars() + " 字，不能按热点摘要写完整文章");
        }
        check(checks, issues, "source_https", snapshot.sourceUrl().startsWith("https://"),
            snapshot.sourceUrl().startsWith("https://") ? "来源为可追溯 HTTPS 地址" : "来源不是 HTTPS 地址");
        check(checks, issues, "source_available", snapshot.segments().size() >= 2,
            "原文分为 " + snapshot.segments().size() + " 段");

        // 覆盖只是风险指标：段落是否“有据”由结构化 Claim 与独立语义复核判断，
        // 不能用相似词覆盖比例直接证明事实，也不能用它单独卡死整篇。
        ClaimVerifier.Report claims = ClaimVerifier.verify(document, ledger, snapshot, false);
        check(checks, issues, "claims", claims.pass(),
            claims.pass() ? "Claim 全部有据" : String.join("；", claims.issues().stream().limit(6).toList()));

        ArticleDocument.ArticleVisual cover = document.cover();
        boolean coverReady = cover != null && (cover.hasAsset()
            || !ArticleDocument.ArticleVisual.DECISION_NONE.equals(cover.decision()));
        check(checks, issues, "cover_decision", coverReady,
            coverReady ? "封面槽位已决策" : "缺少封面视觉决策");
        checkInlineVisuals(document, checks, issues);

        if (plan != null && plan.isObject()) {
            String category = plan.path("category").asString("");
            check(checks, issues, "topic_whitelist", TOPICS.contains(category),
                "题材 " + category + " 是否在自动白名单");
            String skeleton = plan.path("skeleton").asString("");
            check(checks, issues, "narrative_skeleton", SKELETONS.contains(skeleton),
                "叙事骨架 " + skeleton);
            check(checks, issues, "editorial_intent",
                !plan.path("angle").asString("").isBlank() && !plan.path("promise").asString("").isBlank(),
                "策划必须给出角度和读者承诺");
            checkEndingQuestion(body, plan, checks, issues);
        } else {
            issues.add("缺少策划案，无法确认题材、骨架和读者承诺");
        }

        return new Report(issues.isEmpty(), List.copyOf(issues), List.copyOf(checks),
            ledger.supportedClaims(), ledger.unsupportedClaims(), ledger.coveredBlocks(), ledger.totalBodyBlocks(),
            slopHits);
    }

    private static boolean leadIsConcrete(String title) {
        String lead = title.codePoints().limit(16)
            .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append)
            .toString();
        return lead.codePoints().anyMatch(Character::isDigit) || lead.matches(".*[A-Za-z]{2,}.*");
    }

    /**
     * 结尾契约：策划给了 {@code ending_question}，正文最后一段就必须用它收尾。
     *
     * <p>比较前去掉空白和常见标点，取尾部 10 个字做包含判断，允许模型保留原句但调整标点的写法。
     */
    private static void checkEndingQuestion(List<ArticleDocument.ArticleBlock> body, JsonNode plan,
                                            List<Check> checks, List<String> issues) {
        String expected = normalize(plan.path("ending_question").asString(""));
        if (expected.isBlank()) {
            return;
        }
        String tail = body.isEmpty() ? "" : normalize(body.getLast().text());
        String probe = expected.length() > 10 ? expected.substring(expected.length() - 10) : expected;
        check(checks, issues, "ending_question", tail.contains(probe),
            tail.contains(probe) ? "结尾沿用编辑简报的收束问题" : "结尾未使用编辑简报的 ending_question 原句");
    }

    private static String normalize(String text) {
        return text.replaceAll("[\\s，。！？；：、“”‘’\"'（）()]", "");
    }

    private static void checkInlineVisuals(ArticleDocument document, List<Check> checks, List<String> issues) {
        List<ArticleDocument.ArticleVisual> inline = document.visuals().stream()
            .filter(v -> ArticleDocument.ArticleVisual.ROLE_INLINE.equals(v.role())).toList();
        int maxInlineImages = 8;
        boolean shape = inline.size() <= maxInlineImages;
        if (!shape) issues.add("正文图片超过 " + maxInlineImages + " 张");
        Set<String> assets = new HashSet<>();
        boolean valid = true;
        for (ArticleDocument.ArticleVisual visual : inline) {
            if (visual.hasAsset() && !assets.add(visual.assetId())) {
                valid = false;
                issues.add("正文重复使用同一张图片：" + visual.assetId());
            }
            if (visual.hasAsset() && visual.caption().isBlank()) {
                valid = false;
                issues.add("图片 " + visual.visualId() + " 缺少图注");
            }
        }
        checks.add(new Check("inline_visuals", shape && valid,
            shape && valid ? "正文图片 " + inline.size() + " 张，图注与去重通过"
                : "正文图片结构不合规"));
    }

    private static void check(List<Check> checks, List<String> issues, String id, boolean pass, String detail) {
        checks.add(new Check(id, pass, detail));
        if (!pass) issues.add(detail);
    }

    public record Check(String id, boolean pass, String detail) { }

    /** 一条模板腔/空话命中：段号从 1 开始，供单段修复定位；不影响门禁原有计数规则。 */
    public record SlopHit(int paragraph, String matched, String pattern) { }

    /** 由配置映射；默认值保证离线单测和未加载 Spring 的场景行为一致。 */
    public record Options(int minBodyChars, int maxBodyChars, int minTitleChars, int maxTitleChars,
                          int minSourceChars, int minParagraphs, int maxParagraphs) {
        public Options(int minBodyChars, int maxBodyChars, int minTitleChars, int maxTitleChars,
                       int minSourceChars) {
            this(minBodyChars, maxBodyChars, minTitleChars, maxTitleChars, minSourceChars, 0, 0);
        }

        public Options {
            minBodyChars = minBodyChars <= 0 ? 1800 : minBodyChars;
            maxBodyChars = maxBodyChars <= 0 ? 3000 : maxBodyChars;
            minTitleChars = minTitleChars <= 0 ? 18 : minTitleChars;
            maxTitleChars = maxTitleChars <= 0 ? 30 : maxTitleChars;
            minSourceChars = minSourceChars <= 0 ? 350 : minSourceChars;
            minParagraphs = minParagraphs <= 0 ? 18 : minParagraphs;
            maxParagraphs = maxParagraphs <= 0 ? 30 : maxParagraphs;
        }

        public static Options defaults() {
            return new Options(1800, 3000, 18, 30, 350, 18, 30);
        }
    }

    public record Report(boolean pass, List<String> issues, List<Check> checks,
                         int supportedClaims, int unsupportedClaims, int coveredBlocks, int totalBodyBlocks,
                         List<SlopHit> slopHits) {
        public Report {
            issues = issues == null ? List.of() : List.copyOf(issues);
            checks = checks == null ? List.of() : List.copyOf(checks);
            slopHits = slopHits == null ? List.of() : List.copyOf(slopHits);
        }

        /** 兼容不关心命中位置的调用方与旧构造。 */
        public Report(boolean pass, List<String> issues, List<Check> checks,
                      int supportedClaims, int unsupportedClaims, int coveredBlocks, int totalBodyBlocks) {
            this(pass, issues, checks, supportedClaims, unsupportedClaims, coveredBlocks, totalBodyBlocks, List.of());
        }

        /** 从 auditJson 还原门禁结论；只用于已持久化的同一份编译结果。旧审计没有 slopHits 时为空列表。 */
        public static Report fromJson(tools.jackson.databind.JsonNode node) {
            if (node == null || !node.isObject()) {
                throw new IllegalArgumentException("gate report 不是 JSON 对象");
            }
            List<String> issues = new java.util.ArrayList<>();
            node.path("issues").forEach(issue -> issues.add(issue.asString()));
            List<Check> checks = new java.util.ArrayList<>();
            for (tools.jackson.databind.JsonNode item : node.path("checks")) {
                checks.add(new Check(item.path("id").asString(), item.path("pass").asBoolean(),
                    item.path("detail").asString()));
            }
            List<SlopHit> slopHits = new java.util.ArrayList<>();
            for (tools.jackson.databind.JsonNode item : node.path("slopHits")) {
                slopHits.add(new SlopHit(item.path("paragraph").asInt(), item.path("matched").asString(),
                    item.path("pattern").asString()));
            }
            return new Report(node.path("pass").asBoolean(), issues, checks,
                node.path("supportedClaims").asInt(), node.path("unsupportedClaims").asInt(),
                node.path("coveredBlocks").asInt(), node.path("totalBodyBlocks").asInt(), slopHits);
        }

        public String summary() {
            return "证据门禁" + (pass ? "通过" : "未通过")
                + "：Claim " + supportedClaims + " 条有据，"
                + unsupportedClaims + " 条无据，段落覆盖 "
                + coveredBlocks + "/" + totalBodyBlocks;
        }
    }
}
