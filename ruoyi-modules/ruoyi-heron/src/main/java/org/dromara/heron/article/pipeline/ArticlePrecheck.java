package org.dromara.heron.article.pipeline;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.dromara.heron.article.claim.NumericTokens;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.quality.ArticleQualityGate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 模型审核前的确定性预检查：结构硬门、标题数字、证据卡引用、配图槽位、重复段落、长句与模板化开头。
 *
 * <p>硬项（结构/证据/图片缺失）在调用审核模型前直接阻断；软项（复述段、长句、重复开头、
 * 重复片段）写入审核轨迹并交给最小修订稿/局部修订，不重复花模型调用去发现同一问题。
 * 同一事实在不同段落解释不同角度是合法的：只有后段没有新增数字且句面高度重合时才判为复述。</p>
 */
final class ArticlePrecheck {

    private static final Pattern SENTENCE_END = Pattern.compile("[。！？!?；;]");
    private static final Pattern BOILERPLATE = Pattern.compile(
        "对你来说|对使用者来说|对.{1,8}来说|换句话说|更重要的是|这也说明|这说明|更值得|说到底|总的来说|不难发现");

    record Finding(String code, String location, String detail, boolean hard) { }

    record Report(List<Finding> findings, boolean hardBlocked, List<String> hints, String summary) {
        List<Finding> soft() {
            return findings.stream().filter(finding -> !finding.hard()).toList();
        }

        ObjectNode toJson() {
            var node = ArticleStageSupport.JSON.createObjectNode();
            node.put("schema", "heron-article-precheck/1");
            node.put("hardBlocked", hardBlocked);
            node.put("summary", summary);
            ArrayNode rows = node.putArray("findings");
            for (Finding finding : findings) {
                rows.addObject().put("code", finding.code()).put("location", finding.location())
                    .put("detail", finding.detail()).put("hard", finding.hard());
            }
            return node;
        }
    }

    private ArticlePrecheck() {
    }

    /**
     * @param offeredParagraphs 已有候选图的段号；null 表示当前上下文没有候选图信息（如离线单测）
     */
    static Report inspect(JsonNode draft, JsonNode plan, String source, ArticleFormatProfile format,
                          Set<Integer> offeredParagraphs) {
        List<Finding> findings = new ArrayList<>();
        ArticleFormatProfile effective = format == null ? ArticleFormatProfile.standard() : format;
        String title = draft.path("title").asString("").strip();
        int titleLength = ArticleQualityGate.codePoints(title);
        if (titleLength < 18 || titleLength > 30) {
            findings.add(new Finding("title_length", "title",
                "标题长度 " + titleLength + " 字，应为 18-30 字", true));
        }
        var titleNumbers = NumericTokens.unsupported(title, source);
        if (!titleNumbers.isEmpty()) {
            findings.add(new Finding("title_numbers", "title",
                "标题数字「" + String.join("、", titleNumbers) + "」在原文找不到依据", true));
        }
        JsonNode paragraphs = draft.path("paragraphs");
        int count = paragraphs.isArray() ? paragraphs.size() : 0;
        int cards = ArticleDrafter.cardsOf(plan);
        var limits = effective.limitsFor(plan == null ? 0 : plan.path("body_target").asInt(0), cards);
        if (count < limits.minParagraphs() || count > limits.maxParagraphs()) {
            findings.add(new Finding("paragraph_count", "article",
                "正文 " + count + " 段，应为 " + limits.minParagraphs() + "-" + limits.maxParagraphs()
                    + " 段（格式 " + effective.id() + "）", true));
        }
        int bodyLength = 0;
        int previousCard = 0;
        List<String> texts = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String text = paragraphs.get(i).path("text").asString("").strip();
            texts.add(text);
            int length = ArticleQualityGate.codePoints(text);
            bodyLength += length;
            int max = i == 0 ? ArticleQualityGate.LEAD_MAX : ArticleQualityGate.MAX_PARAGRAPH;
            if (length < ArticleQualityGate.MIN_PARAGRAPH || length > max) {
                findings.add(new Finding("paragraph_length", "paragraph:" + (i + 1),
                    "第 " + (i + 1) + " 段长度 " + length + " 字，应为 " + ArticleQualityGate.MIN_PARAGRAPH
                        + "-" + max + " 字", true));
            }
            int card = paragraphs.get(i).path("card").asInt(0);
            if (cards > 0 && (card < 1 || card > cards || card < previousCard)) {
                findings.add(new Finding("card_ref", "paragraph:" + (i + 1),
                    "第 " + (i + 1) + " 段 card=" + card + " 不在 1-" + cards + " 或不递增", true));
            }
            if (card > 0) previousCard = card;
            if (offeredParagraphs != null && paragraphs.get(i).has("image_query")
                && !offeredParagraphs.contains(i + 1)) {
                findings.add(new Finding("image_offer_missing", "paragraph:" + (i + 1),
                    "第 " + (i + 1) + " 段带配图意图但视觉阶段没有可用候选", true));
            }
        }
        if (bodyLength < limits.minBody() || bodyLength > limits.maxBody()) {
            findings.add(new Finding("body_length", "article",
                "正文 " + bodyLength + " 字，应为 " + limits.minBody() + "-" + limits.maxBody() + " 字", true));
        }
        duplicateFindings(paragraphs, texts, findings);
        sentenceFinding(texts, findings);
        openingFinding(texts, findings);
        boilerplateFinding(texts, findings);
        repeatedPhraseFinding(texts, findings);

        boolean hard = findings.stream().anyMatch(Finding::hard);
        List<String> hints = new ArrayList<>();
        for (Finding finding : findings) {
            if (!finding.hard() && hints.size() < 12) hints.add(finding.detail());
        }
        String summary = findings.isEmpty() ? "确定性预检查通过"
            : (hard ? "确定性预检查阻断：" : "确定性预检查提示：")
                + findings.stream().map(Finding::detail).distinct().limit(4).reduce((a, b) -> a + "；" + b).orElse("");
        return new Report(List.copyOf(findings), hard, List.copyOf(hints), summary);
    }

    /** 精确重复与「同卡相邻段、无新增数字、句面高度重合」的复述；同一事实换角度解释不在此列。 */
    private static void duplicateFindings(JsonNode paragraphs, List<String> texts, List<Finding> findings) {
        for (int i = 0; i < texts.size(); i++) {
            for (int j = i + 1; j < texts.size(); j++) {
                String a = ArticleQualityGate.normalize(texts.get(i));
                String b = ArticleQualityGate.normalize(texts.get(j));
                if (a.isEmpty() || b.isEmpty()) continue;
                int cardI = paragraphs.get(i).path("card").asInt(0);
                int cardJ = paragraphs.get(j).path("card").asInt(0);
                if (a.equals(b)) {
                    findings.add(new Finding("duplicate_exact", "paragraphs:" + (i + 1) + "," + (j + 1),
                        "第 " + (i + 1) + " 段与第 " + (j + 1) + " 段文字完全相同；删去后段或合并", false));
                    continue;
                }
                // 只比较相隔不远的段：同一张卡展开一到两段；跨卡复述结论用更高的句面重合阈值。
                if (j - i > 3 || cardJ < cardI) continue;
                double overlap = containment(a, b);
                if (cardI != cardJ) {
                    if (cardI <= 0 || cardJ <= 0 || overlap < 0.5 || hasNewNumbers(texts.subList(i, j), texts.get(j))) {
                        continue;
                    }
                    findings.add(new Finding("duplicate_cross_card", "paragraphs:" + (i + 1) + "," + (j + 1),
                        String.format(Locale.ROOT,
                            "第 %d 段与第 %d 段（分别为卡 %d、卡 %d）句面重合 %.0f%% 且第 %d 段没有新增数字或条件，疑似复述结论；"
                                + "按本段证据卡职责改写或删去，不要跨卡重述",
                            i + 1, j + 1, cardI, cardJ, overlap * 100, j + 1), false));
                    continue;
                }
                if (overlap < 0.45) continue;
                if (hasNewNumbers(texts.subList(i, j), texts.get(j))) continue;
                findings.add(new Finding("duplicate_paragraph", "paragraphs:" + (i + 1) + "," + (j + 1),
                    String.format(Locale.ROOT,
                        "第 %d 段与第 %d 段同属卡 %d，句面重合 %.0f%% 且第 %d 段没有新增数字或条件，判定为复述；"
                            + "删去或合并后段，或改写成本卡尚未展开的新信息，不要换说法重述",
                        i + 1, j + 1, cardJ, overlap * 100, j + 1), false));
            }
        }
    }

    private static boolean hasNewNumbers(List<String> earlier, String current) {
        Set<String> known = new HashSet<>();
        for (String text : earlier) {
            for (String token : NumericTokens.extract(text)) known.add(normalizeToken(token));
        }
        for (String token : NumericTokens.extract(current)) {
            if (!known.contains(normalizeToken(token))) return true;
        }
        return false;
    }

    private static String normalizeToken(String token) {
        return token.replaceAll("[\\h,，]", "").replace('％', '%').replace('−', '-');
    }

    /** 以短段句面重合度衡量复述：交集除以较短一段的 bigram 数，避免长短段惩罚。 */
    static double containment(String a, String b) {
        Set<String> bigramsA = bigrams(a);
        Set<String> bigramsB = bigrams(b);
        if (bigramsA.isEmpty() || bigramsB.isEmpty()) return 0;
        int shared = 0;
        for (String gram : bigramsA) if (bigramsB.contains(gram)) shared++;
        return (double) shared / Math.min(bigramsA.size(), bigramsB.size());
    }

    private static Set<String> bigrams(String text) {
        String clean = text.replaceAll("[^\\p{IsHan}A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
        Set<String> grams = new LinkedHashSet<>();
        for (int i = 0; i + 1 < clean.length(); i++) grams.add(clean.substring(i, i + 2));
        return grams;
    }

    private static void sentenceFinding(List<String> texts, List<Finding> findings) {
        List<Integer> lengths = new ArrayList<>();
        List<String> longOnes = new ArrayList<>();
        for (int i = 0; i < texts.size(); i++) {
            for (String part : SENTENCE_END.split(texts.get(i))) {
                int length = ArticleQualityGate.codePoints(part.trim());
                if (length == 0) continue;
                lengths.add(length);
                if (length > 55 && longOnes.size() < 6) longOnes.add("第 " + (i + 1) + " 段 " + length + " 字");
            }
        }
        if (lengths.isEmpty()) return;
        double avg = lengths.stream().mapToInt(Integer::intValue).average().orElse(0);
        int max = lengths.stream().mapToInt(Integer::intValue).max().orElse(0);
        if (avg > 30 || max > 55) {
            findings.add(new Finding("sentence_length", "paragraphs",
                "平均句长 " + Math.round(avg) + " 字、最长 " + max + " 字；把长句拆成 45 字以内的短句，保留条件与限定词"
                    + (longOnes.isEmpty() ? "" : "（" + String.join("，", longOnes) + "）"), false));
        }
    }

    private static void openingFinding(List<String> texts, List<Finding> findings) {
        Map<String, List<Integer>> heads = new LinkedHashMap<>();
        for (int i = 0; i < texts.size(); i++) {
            String text = texts.get(i).replaceAll("^[\\s“”\"']+", "");
            String head = text.length() >= 4 ? text.substring(0, 4) : text;
            if (!head.isEmpty()) heads.computeIfAbsent(head, key -> new ArrayList<>()).add(i + 1);
        }
        for (var entry : heads.entrySet()) {
            if (entry.getValue().size() >= 3) {
                findings.add(new Finding("repeated_opening", "paragraphs",
                    "第 " + entry.getValue() + " 段都以「" + entry.getKey() + "」开头；换成具体主语或动作开头", false));
            }
        }
    }

    private static void boilerplateFinding(List<String> texts, List<Finding> findings) {
        Map<String, Integer> hits = new LinkedHashMap<>();
        for (String text : texts) {
            var matcher = BOILERPLATE.matcher(text);
            while (matcher.find()) hits.merge(matcher.group(), 1, Integer::sum);
        }
        List<String> repeated = hits.entrySet().stream().filter(entry -> entry.getValue() >= 2)
            .map(entry -> "「" + entry.getKey() + "」×" + entry.getValue()).toList();
        if (!repeated.isEmpty()) {
            findings.add(new Finding("boilerplate", "paragraphs",
                "模板化过渡/总结语重复：" + String.join("、", repeated) + "；删掉或改成具体事实衔接", false));
        }
    }

    private static void repeatedPhraseFinding(List<String> texts, List<Finding> findings) {
        Map<String, Integer> firstParagraph = new LinkedHashMap<>();
        Map<String, Integer> repeated = new LinkedHashMap<>();
        for (int p = 0; p < texts.size(); p++) {
            String clean = texts.get(p).replaceAll("\\s+", "");
            Set<String> local = new HashSet<>();
            for (int i = 0; i + 16 <= clean.length(); i++) {
                String window = clean.substring(i, i + 16);
                if (!local.add(window)) continue;
                Integer before = firstParagraph.putIfAbsent(window, p);
                if (before != null && before != p) repeated.putIfAbsent(window, before);
            }
        }
        if (!repeated.isEmpty()) {
            List<String> examples = new ArrayList<>();
            for (var entry : repeated.entrySet()) {
                if (examples.size() >= 3) break;
                examples.add("「" + entry.getKey() + "」（第 " + (entry.getValue() + 1) + " 段起）");
            }
            findings.add(new Finding("repeated_phrase", "paragraphs",
                "跨段重复的 16 字片段：" + String.join("、", examples) + "；同义重述改为删去或换新角度", false));
        }
    }
}
