package org.dromara.heron.article.pipeline;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.intake.research.ArticleResearchPackage;
import org.dromara.heron.intake.research.ResearchRef;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ArticleEvidenceTextTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void datasetRendersWholeSentencesWithPrecomputedComparisons() {
        ArticleEvidenceText.Rendered r = ArticleEvidenceText.render(dataset(snapshot("annual",
            new Object[][]{{"2023", 150}, {"2024", 145}, {"2025", 160}, {"2026", 138}})));

        assertThat(r.url()).isEqualTo("https://earthquake.usgs.gov/fdsnws/event/1/");
        assertThat(r.text())
            .contains("最新一期是2026 年，全球 6 级及以上地震次数为 138 次。")
            .contains("与上一期2025 年的 160 次相比，低 22 次，变化幅度为 -13.8%。")
            .contains("与首期2023 年的 150 次相比，低 12 次，变化幅度为 -8.0%。")
            .contains("除最新一期外，前 3 期的平均值为 151.7 次。")
            .contains("按数值从高到低，最新一期在 4 期中排第 4 位。")
            .contains("2024 年，全球 6 级及以上地震次数为 145 次。");
        for (String line : r.text().split("\n")) {
            if (!line.isBlank()) assertThat(line).endsWith("。");
        }
        JsonNode brief = JSON.readTree(r.brief());
        assertThat(brief.path("confirmed_facts").size()).isBetween(1, ArticleEvidenceText.MAX_BRIEF_FACTS);
        assertThat(brief.path("confirmed_facts").get(0).path("sources").get(0).asInt()).isEqualTo(1);
        assertThat(brief.path("gaps").toString()).contains("不解释原因");
        assertThat(r.body(null).htmlSha256()).isEqualTo(r.sha256());
    }

    @Test
    void percentagesAreOmittedWhenSeriesCrossesZero() {
        ObjectNode s = snapshot("annual", new Object[][]{{"2024", -2.6}, {"2025", 0.4}, {"2026", 2.9}});
        s.withObject("metric").put("unit", "°C").put("precision", 1);
        String text = ArticleEvidenceText.render(dataset(s)).text();
        assertThat(text).contains("与上一期2025 年的 0.4 °C相比，高 2.5 °C。").doesNotContain("%");
    }

    @Test
    void dailySeriesGetsMonthlyDigestBeforeRawRows() {
        Object[][] rows = new Object[70][];
        for (int i = 0; i < rows.length; i++) {
            rows[i] = new Object[]{"2026-" + (i < 31 ? "01-" + pad(i + 1) : i < 59 ? "02-" + pad(i - 30) : "03-" + pad(i - 58)),
                2200 + i};
        }
        String text = ArticleEvidenceText.render(dataset(snapshot("daily", rows))).text();
        assertThat(text.indexOf("以下是按月汇总。")).isPositive().isLessThan(text.indexOf("以下是逐期原始数据。"));
        assertThat(text).contains("2026 年 2 月，全球 6 级及以上地震次数的月均值为 2244.5 次，月内最高 2258，最低 2231。");
    }

    @Test
    void datasetGateNamesTheReason() {
        ObjectNode wrongContract = snapshot("annual", new Object[][]{{"2025", 1}, {"2026", 2}});
        wrongContract.put("contract", "dataset/0");
        assertCode(dataset(wrongContract), "article_evidence_dataset:contract");

        ObjectNode plainHttp = snapshot("annual", new Object[][]{{"2025", 1}, {"2026", 2}});
        plainHttp.put("source_url", "http://example.com/data");
        assertCode(dataset(plainHttp), "article_evidence_dataset:source_url");

        assertCode(dataset(snapshot("annual", new Object[][]{{"2026", 1}, {"2025", 2}})),
            "article_evidence_dataset:rows_order");
        assertCode(dataset(snapshot("annual", new Object[][]{{"2026", 1}})), "article_evidence_dataset:rows");

        ObjectNode ranking = snapshot("annual", new Object[][]{{"2025", 1}, {"2026", 2}});
        ranking.put("shape", "rows");
        assertCode(dataset(ranking), "article_evidence_dataset:shape_unsupported");

        assertThatThrownBy(() -> ArticleEvidenceText.render(dataset(
            snapshot("annual", new Object[][]{{"2025", 1}, {"2026", 2}}).put("data_sha256", ""))))
            .isInstanceOf(HeronBusinessException.class)
            .hasMessageContaining("usgs-m6-ytd");
    }

    @Test
    void trendRendersVerdictAndLimitsAndRejectsThinSamples() {
        ArticleEvidenceText.Rendered r = ArticleEvidenceText.render(trend(trendJson("sustained_up", "持续上行", 36)));
        assertThat(r.url()).isEqualTo("https://zh.wikipedia.org/wiki/x");
        assertThat(r.text())
            .contains("判定区间从2023 年 12 月到2026 年 11 月，共 36 期。")
            .contains("第 2 段从2024 年 12 月到2025 年 11 月，共 12 期，中位数为 2400 次，比上一段高。")
            .contains("按系统阈值，这段走势判定为持续上行。")
            .contains("变化原因与后续走势属于推测，需另行取证后才能上画面。");
        assertThat(JSON.readTree(r.brief()).path("gaps").toString()).contains("持续上行");

        assertCode(trend(trendJson("insufficient", "样本不足", 5)), "article_evidence_trend:insufficient");
        ObjectNode noUrl = trendJson("sustained_up", "持续上行", 36);
        ((ObjectNode) noUrl.withArray("evidence").get(0)).put("source_url", "");
        assertCode(trend(noUrl), "article_evidence_trend:source_url");
    }

    @Test
    void knowledgeKeepsEntryTextVerbatimAndRejectsExpiredOrUncitable() {
        ArticleEvidenceText.Rendered r = ArticleEvidenceText.render(knowledge(List.of(
            entry("zhwiki:冬至", "https://zh.wikipedia.org/w/index.php?oldid=1", "冬至是二十四节气之一。\n北方有吃饺子的习俗。", false))));
        assertThat(r.text()).contains("以下是知识条目「冬至」，版本 rev1，出处 https://zh.wikipedia.org/w/index.php?oldid=1。")
            .contains("冬至是二十四节气之一。\n北方有吃饺子的习俗。");
        assertThat(r.url()).isEqualTo("https://zh.wikipedia.org/w/index.php?oldid=1");

        assertCode(knowledge(List.of(entry("a", "https://x.org/a", "正文。", true))), "article_evidence_knowledge_pack:expired");
        assertCode(knowledge(List.of(entry("a", "http://x.org/a", "正文。", false))),
            "article_evidence_knowledge_pack:citation_url");
        assertCode(knowledge(List.of()), "article_evidence_knowledge_pack:entries_missing");
    }

    @Test
    void newsIsNotRenderedHere() {
        ArticleResearchPackage news = ArticleResearchPackage.news(ResearchRef.news("1", "https://a.cn/1"), "t",
            "<p>x</p>", ArticleResearchPackage.BODY_FETCHED, null, null, List.of(), null);
        assertCode(news, "article_evidence_source_type:news");
    }

    @Test
    void dateReadingFollowsCadence() {
        assertThat(ArticleEvidenceText.when("2026")).isEqualTo("2026 年");
        assertThat(ArticleEvidenceText.when("2026-03")).isEqualTo("2026 年 3 月");
        assertThat(ArticleEvidenceText.when("2026-03-02")).isEqualTo("2026 年 3 月 2 日");
        assertThat(ArticleEvidenceText.when("Q1")).isEqualTo("Q1");
    }

    // ------------------------------------------------------------ fixtures

    private static void assertCode(ArticleResearchPackage pkg, String code) {
        assertThatThrownBy(() -> ArticleEvidenceText.render(pkg))
            .isInstanceOfSatisfying(HeronBusinessException.class, e -> assertThat(e.getCode()).isEqualTo(code));
    }

    private static String pad(int day) {
        return day < 10 ? "0" + day : String.valueOf(day);
    }

    private static ObjectNode snapshot(String cadence, Object[][] rows) {
        ObjectNode s = JSON.createObjectNode();
        s.put("contract", "dataset/1");
        s.put("source_key", "usgs-m6-ytd");
        s.put("source_name", "USGS 地震目录");
        s.put("source_url", "https://earthquake.usgs.gov/fdsnws/event/1/");
        s.put("retrieved_at", "2026-12-14T06:00:00Z");
        s.putObject("license").put("attribution", "来源：USGS 地震目录");
        s.putObject("metric").put("key", "m6").put("label", "全球 6 级及以上地震次数").put("unit", "次").put("precision", 0);
        s.put("cadence", cadence);
        s.put("shape", "wide");
        ArrayNode data = s.putArray("rows");
        for (Object[] row : rows) {
            ArrayNode r = data.addArray().add((String) row[0]);
            if (row[1] instanceof Integer i) r.add(i);
            else r.add((Double) row[1]);
        }
        s.put("data_sha256", "abc");
        return s;
    }

    private static ArticleResearchPackage dataset(ObjectNode snapshot) {
        var data = new ArticleResearchPackage.DataEntry("usgs-m6-ytd", "2026-12-14T06:00:00Z", "annual", "次", "m6",
            "abc", "limit=30", snapshot.toString());
        return ArticleResearchPackage.dataset(ResearchRef.dataset("usgs-m6-ytd", "annual"), "USGS", data, List.of(), null);
    }

    private static ObjectNode trendJson(String verdict, String label, int points) {
        ObjectNode t = JSON.createObjectNode();
        t.put("contract", "trend/1");
        t.putObject("metric").put("key", "pv").put("label", "中文维基「x」月浏览量").put("unit", "次").put("precision", 0);
        t.put("points", points);
        t.put("verdict", verdict);
        t.put("label", label);
        t.putObject("period").put("from", "2023-12").put("to", "2026-11");
        t.putObject("first").put("date", "2023-12").put("value", 1800.0);
        t.putObject("last").put("date", "2026-11").put("value", 3100.0);
        t.putObject("min").put("date", "2024-02").put("value", 1500.0);
        t.putObject("max").put("date", "2026-10").put("value", 3400.0);
        t.put("net_change_pct", 72.22);
        t.put("median_shift_pct", 40.5);
        ArrayNode segs = t.putArray("segments");
        segs.addObject().put("index", 1).put("from", "2023-12").put("to", "2024-11").put("points", 12).put("median", 2000.0).put("direction", "flat");
        segs.addObject().put("index", 2).put("from", "2024-12").put("to", "2025-11").put("points", 12).put("median", 2400.0).put("direction", "up");
        segs.addObject().put("index", 3).put("from", "2025-12").put("to", "2026-11").put("points", 12).put("median", 2810.0).put("direction", "up");
        t.withArray("evidence").addObject().put("role", "primary").put("source_name", "维基媒体页面浏览统计")
            .put("source_url", "https://zh.wikipedia.org/wiki/x");
        t.putArray("limits").add("变化原因与后续走势属于推测，需另行取证后才能上画面");
        t.put("speculation_boundary", "本判定只陈述所给区间内已经发生的变化");
        return t;
    }

    private static ArticleResearchPackage trend(ObjectNode json) {
        var entry = new ArticleResearchPackage.TrendEntry("zhwiki-pv-x", "2023-12..2026-11", json.path("points").asInt(),
            json.path("verdict").asString(""), "pv", "次", json.toString());
        return ArticleResearchPackage.trend(ResearchRef.trend("zhwiki-pv-x", "monthly"), "x", entry, List.of(), null);
    }

    private static ArticleResearchPackage.KnowledgeEntry entry(String id, String url, String plain, boolean expired) {
        return new ArticleResearchPackage.KnowledgeEntry(id, "rev1", url, "冬至", plain, expired);
    }

    private static ArticleResearchPackage knowledge(List<ArticleResearchPackage.KnowledgeEntry> entries) {
        return ArticleResearchPackage.knowledge(ResearchRef.knowledgePack("zhwiki-k01", "rev1", List.of("zhwiki:冬至")),
            "冬至", entries, List.of(), null);
    }
}
