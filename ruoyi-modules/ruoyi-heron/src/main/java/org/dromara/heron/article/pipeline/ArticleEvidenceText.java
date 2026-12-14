package org.dromara.heron.article.pipeline;

import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.intake.research.ArticleResearchPackage;
import org.dromara.heron.intake.research.SourceType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.dromara.heron.article.pipeline.ArticleModelCall.denied;

/**
 * 非新闻研究包的写作证据闸：把冻结快照确定性地渲染成「整句证据文本」和一份研究简报。
 *
 * <p>下游策划、初稿、Claim 编译和定向修复只认「证据文本 + 来源链接」：引文必须是证据里逐字的整句，
 * 标题和正文里的数字必须能在证据里找到。数据集、趋势、知识包在这里落成同一形态后，走与新闻完全相同的
 * 引文闸和数字闸，不另开宽松通道。</p>
 *
 * <ul>
 *   <li>每句以句号结尾，便于整句引用；</li>
 *   <li>变化量、排名、均值由代码算好写进证据——模型只能引用，不能自己换算；</li>
 *   <li>证据不全直接拒绝，错误码 {@code article_evidence_<来源类型>:<原因>}，消息里带快照项 id。</li>
 * </ul>
 */
final class ArticleEvidenceText {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 日频超过这么多期时先给月度汇总：模型输入窗口有限，原始逐日数据放在最后。 */
    static final int DAILY_DIGEST_THRESHOLD = 62;
    /** 与研究简报契约一致：confirmed_facts 最多 12 条。 */
    static final int MAX_BRIEF_FACTS = 12;
    /** 与 TrendAnalysis 的最少期数一致；少于这个数不写趋势。 */
    static final int MIN_TREND_POINTS = 8;

    private ArticleEvidenceText() {
    }

    /**
     * 渲染结果。{@code text} 是唯一事实源（策划 body、Claim 编译、修复定位都用它）；
     * {@code brief} 是研究简报 JSON，只指路，不替任何引文背书。
     */
    record Rendered(String sourceType, String itemId, String url, String text, String brief) {
        String sha256() {
            return DigestUtil.sha256Hex(text.getBytes(StandardCharsets.UTF_8));
        }

        /** 适配旧的正文契约：下游只读其中的链接与哈希，正文字段放证据文本本身。 */
        NewsArticleBody body(LocalDateTime fetchedAt) {
            return new NewsArticleBody(url, fetchedAt, text, sha256());
        }
    }

    /** 只接非新闻研究包；新闻必须走原站正文取证。 */
    static Rendered render(ArticleResearchPackage pkg) {
        if (pkg == null) throw denied("article_evidence_package", "研究包为空");
        return switch (pkg.sourceType()) {
            case SourceType.DATASET -> dataset(pkg);
            case SourceType.TREND -> trend(pkg);
            case SourceType.KNOWLEDGE_PACK -> knowledge(pkg);
            default -> throw denied("article_evidence_source_type:" + pkg.sourceType(),
                "新闻来源按原站正文取证，不走证据渲染: " + pkg.sourceType());
        };
    }

    // ---------------------------------------------------------------- dataset

    private static Rendered dataset(ArticleResearchPackage pkg) {
        ArticleResearchPackage.DataEntry data = pkg.data();
        String id = data == null ? "?" : String.valueOf(data.datasetId());
        if (data == null || blank(data.snapshotJson())) {
            throw reject(SourceType.DATASET, "snapshot_missing", id, "研究包没有数据集快照");
        }
        JsonNode s = parse(data.snapshotJson(), SourceType.DATASET, id);
        require("dataset/1".equals(s.path("contract").asString("")), SourceType.DATASET, "contract", id,
            "快照契约不是 dataset/1");
        String shape = s.path("shape").asString("");
        require("wide".equals(shape), SourceType.DATASET, "shape_unsupported", id,
            "图文目前只写时间序列（wide），当前形态是 " + shape);
        String url = s.path("source_url").asString("");
        require(https(url), SourceType.DATASET, "source_url", id, "快照来源不是 https 地址: " + url);
        require(!blank(s.path("data_sha256").asString("")), SourceType.DATASET, "digest", id, "快照缺少 data_sha256");
        Metric metric = metric(s.path("metric"), SourceType.DATASET, id);
        List<Point> points = points(s.path("rows"), id);
        String cadence = s.path("cadence").asString("");
        String sourceName = s.path("source_name").asString(id);

        Sentences out = new Sentences();
        out.add("本材料是一份数据快照，来源为" + sourceName);
        out.add("数据取自 " + url + "，取数时间为 " + day(s.path("retrieved_at").asString("")));
        out.add("统计指标为" + metric.label() + "，单位是" + metric.unit());
        out.add("数据共 " + points.size() + " 期，从" + when(points.getFirst().date()) + "到"
            + when(points.getLast().date()));
        String attribution = s.path("license").path("attribution").asString("");
        if (!blank(attribution)) out.add("引用时须注明" + attribution);

        List<String> facts = derivedFacts(points, metric, cadence);
        out.section("以下事实由上述数据直接计算得出");
        facts.forEach(out::add);
        if ("daily".equals(cadence) && points.size() > DAILY_DIGEST_THRESHOLD) {
            out.section("以下是按月汇总");
            monthlyDigest(points, metric).forEach(out::add);
        }
        out.section("以下是逐期原始数据");
        for (Point p : points) {
            out.add(when(p.date()) + "，" + metric.label() + "为 " + metric.format(p.value()) + " " + metric.unit());
        }

        String brief = brief(facts, facts.subList(0, Math.min(2, facts.size())),
            List.of("本材料是数据快照，不是新闻事件：没有当事人、发布会或现场经过。"),
            List.of(
                "数据只记录数值，不解释原因：变化原因、责任方和后续走势都不能写成事实。",
                "数字只能原样引用材料里的整句；需要的比较已经算好，不要自行换算、相加或求百分比。",
                "标题和开头先回答题目里的问题，用最新一期和对比数字说话。"));
        return new Rendered(SourceType.DATASET, id, url, out.text(), brief);
    }

    /** 由序列直接算出的对比事实；只含加减、均值、排名，不做拟合与外推。 */
    static List<String> derivedFacts(List<Point> points, Metric m, String cadence) {
        List<String> facts = new ArrayList<>();
        Point last = points.getLast();
        Point prev = points.get(points.size() - 2);
        Point first = points.getFirst();
        boolean percent = points.stream().allMatch(p -> p.value().signum() > 0);
        facts.add("最新一期是" + when(last.date()) + "，" + m.label() + "为 " + m.format(last.value()) + " " + m.unit());
        facts.add(compare("与上一期" + when(prev.date()) + "的 " + m.format(prev.value()) + " " + m.unit() + "相比",
            prev.value(), last.value(), m, percent));
        if (points.size() > 2) {
            facts.add(compare("与首期" + when(first.date()) + "的 " + m.format(first.value()) + " " + m.unit() + "相比",
                first.value(), last.value(), m, percent));
        }
        if ("monthly".equals(cadence)) {
            String lastYear = sameMonthLastYear(last.date());
            points.stream().filter(p -> p.date().equals(lastYear)).findFirst().ifPresent(p -> facts.add(
                compare("与去年同月" + when(p.date()) + "的 " + m.format(p.value()) + " " + m.unit() + "相比",
                    p.value(), last.value(), m, percent)));
        }
        Point max = points.getFirst();
        Point min = points.getFirst();
        for (Point p : points) {
            if (p.value().compareTo(max.value()) > 0) max = p;
            if (p.value().compareTo(min.value()) < 0) min = p;
        }
        facts.add("这 " + points.size() + " 期中最高的是" + when(max.date()) + "，为 " + m.format(max.value()) + " " + m.unit());
        facts.add("这 " + points.size() + " 期中最低的是" + when(min.date()) + "，为 " + m.format(min.value()) + " " + m.unit());
        if (points.size() > 2) {
            List<Point> earlier = points.subList(0, points.size() - 1);
            BigDecimal mean = mean(earlier);
            facts.add("除最新一期外，前 " + earlier.size() + " 期的平均值为 " + m.formatMean(mean) + " " + m.unit());
            facts.add(compare("最新一期与这个平均值相比", mean, last.value(), m, percent));
        }
        long higher = points.stream().filter(p -> p.value().compareTo(last.value()) > 0).count();
        long ties = points.stream().filter(p -> p.value().compareTo(last.value()) == 0).count() - 1;
        facts.add("按数值从高到低，最新一期在 " + points.size() + " 期中排第 " + (higher + 1) + " 位"
            + (ties > 0 ? "，与另外 " + ties + " 期并列" : ""));
        return facts;
    }

    private static List<String> monthlyDigest(List<Point> points, Metric m) {
        Map<String, List<Point>> months = new LinkedHashMap<>();
        for (Point p : points) {
            if (p.date().length() >= 7) months.computeIfAbsent(p.date().substring(0, 7), k -> new ArrayList<>()).add(p);
        }
        List<String> lines = new ArrayList<>();
        months.forEach((month, items) -> {
            BigDecimal max = items.stream().map(Point::value).reduce(BigDecimal::max).orElseThrow();
            BigDecimal min = items.stream().map(Point::value).reduce(BigDecimal::min).orElseThrow();
            lines.add(when(month) + "，" + m.label() + "的月均值为 " + m.formatMean(mean(items)) + " " + m.unit()
                + "，月内最高 " + m.format(max) + "，最低 " + m.format(min));
        });
        return lines;
    }

    // ---------------------------------------------------------------- trend

    private static Rendered trend(ArticleResearchPackage pkg) {
        ArticleResearchPackage.TrendEntry entry = pkg.trend();
        String id = entry == null ? "?" : String.valueOf(entry.trendSource());
        if (entry == null || blank(entry.verifiableJson())) {
            throw reject(SourceType.TREND, "verdict_missing", id, "研究包没有可复核的趋势判定");
        }
        JsonNode t = parse(entry.verifiableJson(), SourceType.TREND, id);
        require("trend/1".equals(t.path("contract").asString("")), SourceType.TREND, "contract", id,
            "趋势判定契约不是 trend/1");
        String verdict = t.path("verdict").asString("");
        int count = t.path("points").asInt(0);
        require(!"insufficient".equals(verdict) && count >= MIN_TREND_POINTS, SourceType.TREND, "insufficient", id,
            "样本不足，不能写趋势：只有 " + count + " 期");
        JsonNode primary = t.path("evidence").path(0);
        String url = primary.path("source_url").asString("");
        if (!https(url) && pkg.ref() != null) url = String.valueOf(pkg.ref().url());
        require(https(url), SourceType.TREND, "source_url", id, "趋势依据的数据没有 https 来源地址");
        Metric metric = metric(t.path("metric"), SourceType.TREND, id);

        Sentences out = new Sentences();
        out.add("本材料是一份趋势判定，依据的数据来源为" + primary.path("source_name").asString(id));
        out.add("数据取自 " + url);
        out.add("统计指标为" + metric.label() + "，单位是" + metric.unit());
        out.add("判定区间从" + when(t.path("period").path("from").asString("")) + "到"
            + when(t.path("period").path("to").asString("")) + "，共 " + count + " 期");
        List<String> facts = new ArrayList<>();
        facts.add("首期" + when(t.path("first").path("date").asString("")) + "为 " + metric.format(t.path("first").path("value"))
            + " " + metric.unit() + "，末期" + when(t.path("last").path("date").asString("")) + "为 "
            + metric.format(t.path("last").path("value")) + " " + metric.unit());
        facts.add("区间内最高是" + when(t.path("max").path("date").asString("")) + "的 " + metric.format(t.path("max").path("value"))
            + " " + metric.unit() + "，最低是" + when(t.path("min").path("date").asString("")) + "的 "
            + metric.format(t.path("min").path("value")) + " " + metric.unit());
        if (t.hasNonNull("net_change_pct")) {
            facts.add("末期较首期的变化幅度为 " + pct(t.path("net_change_pct")) + "%");
        }
        JsonNode segments = t.path("segments");
        for (int i = 0; i < segments.size(); i++) {
            JsonNode seg = segments.get(i);
            String direction = switch (seg.path("direction").asString("")) {
                case "up" -> "，比上一段高";
                case "down" -> "，比上一段低";
                default -> i == 0 ? "" : "，与上一段持平";
            };
            facts.add("第 " + (i + 1) + " 段从" + when(seg.path("from").asString("")) + "到" + when(seg.path("to").asString(""))
                + "，共 " + seg.path("points").asInt() + " 期，中位数为 " + metric.format(seg.path("median")) + " "
                + metric.unit() + direction);
        }
        if (t.hasNonNull("median_shift_pct")) {
            facts.add("三段中位数从第一段到第三段的变化幅度为 " + pct(t.path("median_shift_pct")) + "%");
        }
        String verdictLabel = t.path("label").asString(verdict);
        facts.add("按系统阈值，这段走势判定为" + verdictLabel);
        out.section("以下是趋势判定的事实");
        facts.forEach(out::add);
        out.section("以下是使用限制");
        List<String> limits = new ArrayList<>();
        t.path("limits").forEach(l -> limits.add(l.asString("")));
        if (!blank(t.path("speculation_boundary").asString(""))) limits.add(t.path("speculation_boundary").asString(""));
        limits.forEach(out::add);

        List<String> gaps = new ArrayList<>(limits);
        gaps.add("只能使用判定给出的说法「" + verdictLabel + "」，不得升级为暴涨、崩盘之类更强的词。");
        gaps.add("指标只代表它本身：浏览量、成交量之类不能替换成别的口径来写。");
        String brief = brief(facts, List.of(facts.getLast()),
            List.of("本材料是按固定阈值算出的趋势判定，不是新闻事件。"), gaps);
        return new Rendered(SourceType.TREND, id, url, out.text(), brief);
    }

    // ---------------------------------------------------------------- knowledge

    private static Rendered knowledge(ArticleResearchPackage pkg) {
        List<ArticleResearchPackage.KnowledgeEntry> entries = pkg.knowledgeEntries();
        String pack = pkg.ref() == null ? "?" : String.valueOf(pkg.ref().packageId());
        if (entries == null || entries.isEmpty()) {
            throw reject(SourceType.KNOWLEDGE_PACK, "entries_missing", pack, "研究包没有知识条目");
        }
        Sentences out = new Sentences();
        out.add("本材料是知识条目整理，共 " + entries.size() + " 条，不是新闻报道");
        for (ArticleResearchPackage.KnowledgeEntry e : entries) {
            String where = pack + "/" + e.entryId();
            require(!e.expired(), SourceType.KNOWLEDGE_PACK, "expired", where, "知识条目已过期");
            require(!blank(e.plain()), SourceType.KNOWLEDGE_PACK, "entry_empty", where, "知识条目没有正文");
            require(https(e.citationUrl()), SourceType.KNOWLEDGE_PACK, "citation_url", where,
                "知识条目出处不是 https 地址: " + e.citationUrl());
            out.section("以下是知识条目「" + e.title() + "」，版本 " + e.version() + "，出处 " + e.citationUrl());
            out.raw(e.plain().strip());
        }
        String url = pkg.ref() != null && https(pkg.ref().url()) ? pkg.ref().url() : entries.getFirst().citationUrl();
        String brief = brief(List.of(), List.of(),
            List.of("本材料是整理过的知识条目，属于二手资料，不是新闻。"),
            List.of(
                "不要写成近日、据报道、最新消息：材料里没有新闻事件。",
                "场景和例子里的事实仍须来自条目；条目没讲的数字和结论不能补。",
                "条目之间说法不一致时并列交代，不替条目下结论。"));
        return new Rendered(SourceType.KNOWLEDGE_PACK, pack, url, out.text(), brief);
    }

    // ---------------------------------------------------------------- helpers

    /** 研究简报，字段与 research-brief.md 的输出契约一致；单一来源，来源编号恒为 1。 */
    private static String brief(List<String> facts, List<String> fresh, List<String> background, List<String> gaps) {
        ObjectNode root = JSON.createObjectNode();
        ArrayNode confirmed = root.putArray("confirmed_facts");
        for (String fact : facts.subList(0, Math.min(MAX_BRIEF_FACTS, facts.size()))) {
            ObjectNode item = confirmed.addObject();
            item.put("fact", sentence(fact));
            item.putArray("sources").add(1);
        }
        root.putArray("conflicts");
        ArrayNode news = root.putArray("new_information");
        fresh.forEach(f -> news.add(sentence(f)));
        ArrayNode bg = root.putArray("background");
        background.forEach(bg::add);
        root.putArray("inferences");
        ArrayNode gap = root.putArray("gaps");
        gaps.forEach(g -> gap.add(sentence(g)));
        return JSON.writeValueAsString(root);
    }

    private static String compare(String prefix, BigDecimal from, BigDecimal to, Metric m, boolean percent) {
        int sign = to.compareTo(from);
        if (sign == 0) return prefix + "，持平";
        String text = prefix + "，" + (sign > 0 ? "高 " : "低 ") + m.format(to.subtract(from).abs()) + " " + m.unit();
        if (percent && from.signum() != 0) {
            BigDecimal change = to.subtract(from).multiply(BigDecimal.valueOf(100)).divide(from.abs(), MathContext.DECIMAL64);
            text += "，变化幅度为 " + change.setScale(1, RoundingMode.HALF_UP).toPlainString() + "%";
        }
        return text;
    }

    private static BigDecimal mean(List<Point> points) {
        BigDecimal sum = points.stream().map(Point::value).reduce(BigDecimal.ZERO, BigDecimal::add);
        return sum.divide(BigDecimal.valueOf(points.size()), MathContext.DECIMAL64);
    }

    private static List<Point> points(JsonNode rows, String id) {
        require(rows.isArray() && rows.size() >= 2, SourceType.DATASET, "rows", id, "快照少于 2 期，无法比较");
        List<Point> points = new ArrayList<>();
        for (JsonNode row : rows) {
            JsonNode value = row.path(1);
            require(row.isArray() && row.size() >= 2 && value.isNumber(), SourceType.DATASET, "row_shape", id,
                "时间序列每行必须是 [日期, 数值]: " + row);
            String date = row.path(0).asString("");
            if (!points.isEmpty()) {
                require(date.compareTo(points.getLast().date()) > 0, SourceType.DATASET, "rows_order", id,
                    "时间序列必须按日期严格升序: " + date);
            }
            points.add(new Point(date, value.decimalValue()));
        }
        return points;
    }

    private static Metric metric(JsonNode node, String type, String id) {
        String label = node.path("label").asString("");
        String unit = node.path("unit").asString("");
        require(!blank(label) && !blank(unit), type, "metric", id, "指标缺少名称或单位");
        return new Metric(label, unit, Math.max(0, Math.min(6, node.path("precision").asInt(2))));
    }

    private static JsonNode parse(String json, String type, String id) {
        try {
            return JSON.readTree(json);
        } catch (RuntimeException e) {
            throw reject(type, "json", id, "快照不是合法 JSON");
        }
    }

    /** 日期按 cadence 原样转成中文读法：2026 → 2026 年，2026-03 → 2026 年 3 月，2026-03-02 → 2026 年 3 月 2 日。 */
    static String when(String date) {
        if (date == null) return "";
        String d = date.strip();
        try {
            if (d.matches("\\d{4}")) return d + " 年";
            if (d.matches("\\d{4}-\\d{2}")) return d.substring(0, 4) + " 年 " + Integer.parseInt(d.substring(5, 7)) + " 月";
            if (d.matches("\\d{4}-\\d{2}-\\d{2}.*")) {
                return d.substring(0, 4) + " 年 " + Integer.parseInt(d.substring(5, 7)) + " 月 "
                    + Integer.parseInt(d.substring(8, 10)) + " 日";
            }
        } catch (NumberFormatException ignored) {
            // 形似日期但不是：原样返回，不猜
        }
        return d;
    }

    private static String day(String iso) {
        return iso == null || iso.length() < 10 ? String.valueOf(iso) : iso.substring(0, 10);
    }

    private static String sameMonthLastYear(String month) {
        if (month == null || !month.matches("\\d{4}-\\d{2}")) return "";
        return (Integer.parseInt(month.substring(0, 4)) - 1) + month.substring(4);
    }

    private static String pct(JsonNode node) {
        return node.decimalValue().setScale(1, RoundingMode.HALF_UP).toPlainString();
    }

    private static String sentence(String text) {
        return text.endsWith("。") ? text : text + "。";
    }

    private static boolean https(String url) {
        return url != null && url.startsWith("https://");
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static void require(boolean ok, String type, String reason, String id, String message) {
        if (!ok) throw reject(type, reason, id, message);
    }

    private static HeronBusinessException reject(String type, String reason, String id, String message) {
        return denied("article_evidence_" + type + ":" + reason, "写作证据闸（" + type + " " + id + "）：" + message);
    }

    /** 时间序列的一期。 */
    record Point(String date, BigDecimal value) {
    }

    /** 指标口径：数值按快照声明的精度输出，均值多保留一位。 */
    record Metric(String label, String unit, int precision) {
        String format(BigDecimal value) {
            return value.setScale(precision, RoundingMode.HALF_UP).toPlainString();
        }

        String format(JsonNode value) {
            return format(value.decimalValue());
        }

        String formatMean(BigDecimal value) {
            return value.setScale(Math.min(6, precision + 1), RoundingMode.HALF_UP).toPlainString();
        }
    }

    /** 逐句拼装：每句独占一行并以句号结尾，分节之间空一行。 */
    private static final class Sentences {
        private final StringBuilder text = new StringBuilder();

        void add(String line) {
            text.append(sentence(line.strip())).append('\n');
        }

        void section(String title) {
            if (!text.isEmpty()) text.append('\n');
            add(title);
        }

        void raw(String block) {
            text.append(block).append('\n');
        }

        String text() {
            return text.toString().strip();
        }
    }
}
