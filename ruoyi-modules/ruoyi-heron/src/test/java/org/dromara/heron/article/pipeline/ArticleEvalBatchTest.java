package org.dromara.heron.article.pipeline;

import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.config.properties.HeronNetworkProperties;
import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.quality.ArticleFormatSelector;
import org.dromara.heron.article.quality.ArticleQualityGate;
import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.intake.research.ArticleResearchPackage;
import org.dromara.heron.intake.research.ResearchRef;
import org.dromara.heron.intake.research.SourceType;
import org.dromara.heron.intake.source.ApacheNewsTransport;
import org.dromara.heron.intake.source.NewsSourceFetcher;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.dromara.heron.kernel.support.ProductionUsageService;
import org.dromara.heron.video.evidence.dataset.DatasetFacts;
import org.dromara.heron.video.evidence.dataset.DatasetSnapshot;
import org.dromara.heron.video.evidence.trend.TrendAnalysis;
import org.dromara.system.api.ConfigService;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * P0 评测基线跑批：按固定选题清单逐题真跑 策划 → 初稿 → 视觉 → 审核 → 组包，产出盲评材料与机器分。
 *
 * <p>走与 V3 六阶段同一组阶段方法，格式按清单显式指定或由 {@link ArticleFormatSelector} 选，
 * 不经旧的一条命令入口（那条入口固定用默认格式）。不调用头条出口。</p>
 *
 * <p>只在显式打开时执行：
 * {@code mvn -pl ruoyi-modules/ruoyi-heron -Plive -Dtest=ArticleEvalBatchTest -Dheron.article.eval=true test}。
 * 可选 {@code -Dheron.article.eval.only=n01,n02}、{@code .label=baseline}、{@code .out=目录}、
 * {@code .cases=清单文件}。用法与评审口径见 {@code src/test/resources/article-eval/README.md}。</p>
 *
 * <p>每题结果分四类：{@code pass} / {@code below_bar}（跑完但未过线）/ {@code rejected}（业务闸具名拒绝）/
 * {@code blocked}（来源类型尚无写作证据闸）。都是基线数据，不算失败；
 * 只有非业务异常记为 {@code error}，全部写完产物后让本测试失败。</p>
 *
 * <p>四类来源都走同一套阶段方法：新闻取原站正文，数据集/趋势/知识包把冻结证据组装成研究包，
 * 经 {@link ArticleEvidenceText} 渲染后进入同一条链路；{@code frozenEvidenceRendersForEveryNonNewsCase}
 * 离线校验 12 道非新闻题的证据都能过闸，不需要出网。</p>
 */
class ArticleEvalBatchTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String DEFAULT_CASES = "/article-eval/topics.jsonl";
    /** 与生产 application-prod.yml 的图源链一致：Pixabay 优先，用不了再走 openverse。 */
    private static final String PROVIDER = "pixabay,openverse";
    private static final SecureRandom RANDOM = new SecureRandom();

    @Test
    void runEvalBatch() throws Exception {
        assumeTrue(Boolean.getBoolean("heron.article.eval"), "需要 -Dheron.article.eval=true 才执行真实出网跑批");
        List<EvalCase> cases = selected(loadCases(System.getProperty("heron.article.eval.cases")),
            System.getProperty("heron.article.eval.only"));
        assertFalse(cases.isEmpty(), "选题清单为空，或 heron.article.eval.only 没有命中任何 id");

        String label = System.getProperty("heron.article.eval.label",
            LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")));
        Path out = Path.of(System.getProperty("heron.article.eval.out", "target/article-eval"))
            .resolve(label).toAbsolutePath();
        Files.createDirectories(out);

        Map<String, String> env = ArticleLivePreviewTest.dotenv(
            Path.of(System.getProperty("heron.env", "D:/zhoupei/heron/.env")));
        assertTrue(env.containsKey("HERON_REAL_MODEL_KEY"), "缺少 HERON_REAL_MODEL_KEY，检查 heron.env 指向");
        ConfigService config = mock(ConfigService.class);
        when(config.getConfigValue("heron.model.base-url")).thenReturn(env.get("HERON_REAL_MODEL_BASE"));
        when(config.getConfigValue("heron.model.name")).thenReturn(env.getOrDefault("HERON_REAL_MODEL", ArticleAutoContent.MODEL));
        when(config.getConfigValue("heron.model.api-key")).thenReturn(env.get("HERON_REAL_MODEL_KEY"));
        Environment spring = mock(Environment.class);
        when(spring.getProperty(anyString())).thenReturn(null);

        List<Row> rows = new ArrayList<>();
        // 代理与运行时同一套配置：直连 pixabay.com 会被 Cloudflare 挑战页挡掉，评测必须走 .env 里的代理。
        try (ApacheNewsTransport transport = new ApacheNewsTransport(network(env))) {
            OpenAiModelClient llm = new OpenAiModelClient(config, spring, mock(ProductionUsageService.class));
            assertTrue(!env.getOrDefault("PIXABAY_API_KEY", "").isBlank(), "缺少 PIXABAY_API_KEY：生产主图源是 Pixabay，评测不能换源跑");
            ArticleImageSources images = new ArticleImageSources(transport, "", env.get("PIXABAY_API_KEY"),
                env.getOrDefault("ARTICLE_IMAGE_CONTACT", ""));
            ArticleAutoContent content = new ArticleAutoContent(llm, images);

            HeronNewsProperties properties = new HeronNewsProperties();
            properties.setAllowedHosts(cases.stream()
                .filter(c -> SourceType.isNews(c.sourceType()))
                .map(c -> URI.create(c.url()).getHost())
                .distinct()
                .toList());
            NewsSourceFetcher fetcher = new NewsSourceFetcher(transport, transport, properties);

            for (EvalCase c : cases) {
                // 单题看门狗：模型或网络卡住时不必等它自己超时（实测有题挂到 6 小时），
                // 超时就记为 timeout 继续下一题，保证整批能跑完。
                Row row = runGuarded(c, content, images, fetcher, out.resolve("cases"), perCaseTimeout());
                rows.add(row);
                System.out.println("EVAL " + c.id() + " status=" + row.status() + " code=" + row.code()
                    + " combined=" + row.combined() + " seconds=" + row.seconds());
            }
        }

        writeScores(out, rows);
        writeAttribution(out, rows);
        writeBlind(out, cases, rows);
        System.out.println("EVAL_OUT=" + out);
        System.out.println("发给评审：blind/ 与 review.csv；不要发 scores.csv、blind-map.csv、cases/");

        List<String> errors = rows.stream().filter(r -> "error".equals(r.status())).map(Row::id).toList();
        assertTrue(errors.isEmpty(), "以下选题因非业务异常失败，原因见 cases/<id>/error.txt：" + errors);
    }

    /** 离线校验：12 道非新闻题的冻结证据都能过写作证据闸，出整句证据文本与研究简报。 */
    @Test
    void frozenEvidenceRendersForEveryNonNewsCase() throws Exception {
        int rendered = 0;
        for (EvalCase c : loadCases(null)) {
            if (SourceType.isNews(c.sourceType())) continue;
            var text = ArticleEvidenceText.render(evalPackage(evidence(c)));
            assertFalse(text.text().isBlank(), c.id() + " 证据文本为空");
            assertTrue(text.text().contains("https://"), c.id() + " 证据文本没有来源地址");
            assertFalse(text.brief().isBlank(), c.id() + " 研究简报为空");
            rendered++;
        }
        assertEquals(12, rendered, "非新闻题应为 12 道");
    }

    /** 单题上限，可按 heron.article.eval.timeout-minutes 调整；默认 45 分钟。 */
    private static java.time.Duration perCaseTimeout() {
        String value = System.getProperty("heron.article.eval.timeout-minutes");
        int minutes = 45;
        try {
            if (value != null && !value.isBlank()) minutes = Math.max(5, Integer.parseInt(value.strip()));
        } catch (NumberFormatException e) {
            System.out.println("EVAL 单题超时配置不合法，使用默认 45 分钟 value=" + value);
        }
        return java.time.Duration.ofMinutes(minutes);
    }

    /** 在独立线程里跑一题；超时后中断并记为 timeout，不把整批拖死。 */
    private static Row runGuarded(EvalCase c, ArticleAutoContent content, ArticleImageSources images,
                                  NewsSourceFetcher fetcher, Path casesDir, java.time.Duration timeout) {
        var result = new java.util.concurrent.atomic.AtomicReference<Row>();
        var failure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        var worker = new Thread(() -> {
            try {
                result.set(runCase(c, content, images, fetcher, casesDir));
            } catch (Throwable e) {
                failure.set(e);
            }
        }, "eval-" + c.id());
        worker.setDaemon(true);
        long started = System.nanoTime();
        worker.start();
        try {
            worker.join(timeout.toMillis());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        if (worker.isAlive()) {
            worker.interrupt();
            System.out.println("EVAL " + c.id() + " status=timeout after " + timeout.toMinutes() + "min");
            return Row.unscored(c, "timeout", timeout.toMinutes() + "min", "timeout", "eval_timeout",
                "单题耗时超过 " + timeout.toMinutes() + " 分钟", 0);
        }
        if (failure.get() != null) {
            System.out.println("EVAL " + c.id() + " status=error reason=" + failure.get().getClass().getSimpleName());
            return Row.unscored(c, "error", "error", "error", failure.get().getClass().getSimpleName(),
                failure.get().getMessage(), 0);
        }
        return result.get();
    }

    private static Row runCase(EvalCase c, ArticleAutoContent content, ArticleImageSources images,
                               NewsSourceFetcher fetcher, Path casesDir) throws Exception {
        boolean explicit = c.format() != null;
        String formatId = explicit ? c.format()
            : ArticleFormatSelector.select(c.title(), c.category(), c.angle(), c.sourceType());
        String formatSource = explicit ? "explicit" : "selector";
        Path dir = casesDir.resolve(c.id());
        Files.createDirectories(dir);
        // 被拒的题也要能复盘：策划、初稿和每轮修订落到 cases/<id>/trace/，否则只剩一句拒稿原因。
        System.setProperty("heron.article.debug-dir", dir.resolve("trace").toString());
        long started = System.nanoTime();
        try {
            ArticleFormatProfile format = ArticleFormatProfile.resolve(formatId);
            ArticleAutoContent.Result result;
            if (SourceType.isNews(c.sourceType())) {
                NewsArticleBody body = fetcher.fetchArticle(URI.create(c.url()), true,
                    ArticleAutoRunner.ARTICLE_MAX_HTML_CODE_POINTS);
                String source = content.source(body, c.selector());
                ArticleAutoContent.PlanStage planned = content.planStage(c.title(), source, null, null, null, format);
                JsonNode draft = content.draftStage(c.title(), body, planned);
                var offers = content.visualStage(draft, PROVIDER);
                result = content.auditStage(c.title(), body, planned, draft, offers, PROVIDER, List.of(source));
            } else {
                // 非新闻走写作证据闸：冻结证据先渲染成整句证据文本，再进同一条策划→审核链路。
                ArticleResearchPackage pkg = evalPackage(evidence(c));
                result = content.generate(c.title(), ArticleEvidenceText.render(pkg), pkg.fetchedAt(),
                    PROVIDER, null, format);
            }

            byte[] zip = new ArticleBundleService(images).build(result.article(), result.picks(), result.qualityReport());
            Files.write(dir.resolve("article.zip"), zip);
            Path bundle = dir.resolve("bundle");
            Files.createDirectories(bundle);
            ArticleLivePreviewTest.unzip(zip, bundle);
            Files.writeString(dir.resolve("quality-report.json"), pretty(result.qualityReport()), StandardCharsets.UTF_8);
            Files.writeString(dir.resolve("article.json"), pretty(result.article()), StandardCharsets.UTF_8);

            JsonNode scores = result.qualityReport().path("scores");
            JsonNode paragraphs = result.article().path("paragraphs");
            int chars = 0;
            for (int i = 0; i < paragraphs.size(); i++) {
                chars += ArticleQualityGate.codePoints(paragraphs.get(i).path("text").asString(""));
            }
            boolean pass = scores.path("pass").asBoolean(false);
            return new Row(c.id(), c.sourceType(), format.id(), formatSource, pass ? "pass" : "below_bar", "",
                pass ? "" : qualityReason(result.qualityReport()),
                scores.path("deterministic").asInt(), scores.path("editorial").asInt(), scores.path("combined").asInt(),
                scores.path("grade").asString(""), pass, chars, paragraphs.size(),
                result.article().path("title").asString(""), seconds(started), bundle.resolve("article.md"));
        } catch (HeronBusinessException e) {
            Files.writeString(dir.resolve("error.txt"), e.getCode() + "\n" + e.getMessage() + "\n", StandardCharsets.UTF_8);
            return Row.unscored(c, formatId, formatSource, "rejected", e.getCode(), brief(e.getMessage()), seconds(started));
        } catch (Exception e) {
            StringWriter trace = new StringWriter();
            e.printStackTrace(new PrintWriter(trace));
            Files.writeString(dir.resolve("error.txt"), trace.toString(), StandardCharsets.UTF_8);
            return Row.unscored(c, formatId, formatSource, "error", e.getClass().getSimpleName(),
                brief(e.getMessage()), seconds(started));
        }
    }

    /** 出网配置：与 application-dev.yml 同源（.env 的 *_NETWORK_PROXY），代理主机清单同档案默认值。 */
    private static HeronNetworkProperties network(Map<String, String> env) {
        var network = new HeronNetworkProperties();
        network.setProxy(env.getOrDefault("HERON_NETWORK_PROXY", ""));
        network.setProxyHosts(List.of("pixabay.com", "api.openverse.org", "www.ithome.com", "www.ifanr.com"));
        System.out.println("EVAL proxy=" + (network.getProxy().isBlank() ? "<direct>" : network.getProxy())
            + " hosts=" + network.getProxyHosts());
        return network;
    }

    /** 非新闻选题的冻结证据文件，按选题清单里的相对路径从测试资源读取。 */
    private static JsonNode evidence(EvalCase c) throws Exception {
        try (InputStream in = ArticleEvalBatchTest.class.getResourceAsStream("/article-eval/" + c.evidence())) {
            assertNotNull(in, "缺少冻结证据 " + c.evidence());
            return JSON.readTree(in.readAllBytes());
        }
    }

    /** 冻结证据 → 研究包：数据集用生产同一组装入口组 dataset/1，趋势判定由 TrendAnalysis 算，不手写结论。 */
    private static ArticleResearchPackage evalPackage(JsonNode fixture) throws Exception {
        String title = fixture.path("title").asString("");
        LocalDateTime at = LocalDateTime.ofInstant(Instant.parse(fixture.path("retrievedAt").asString("")),
            ZoneOffset.UTC);
        String type = fixture.path("sourceType").asString("");
        if (SourceType.KNOWLEDGE_PACK.equals(type)) {
            List<ArticleResearchPackage.KnowledgeEntry> entries = new ArrayList<>();
            for (JsonNode e : fixture.path("entries")) {
                entries.add(new ArticleResearchPackage.KnowledgeEntry(e.path("entryId").asString(""),
                    e.path("version").asString(""), e.path("citationUrl").asString(""),
                    e.path("title").asString(""), e.path("plain").asString(""), false));
            }
            List<String> ids = entries.stream().map(ArticleResearchPackage.KnowledgeEntry::entryId).toList();
            String version = entries.isEmpty() ? "" : entries.getFirst().version();
            return ArticleResearchPackage.knowledge(
                ResearchRef.knowledgePack(fixture.path("packageId").asString(""), version, ids), title, entries,
                List.of(), at);
        }
        JsonNode spec = fixture.path("spec");
        String key = spec.path("sourceKey").asString("");
        String window = spec.path("cadence").asString("");
        JsonNode snapshot = snapshot(fixture);
        if (SourceType.TREND.equals(type)) {
            JsonNode trend = TrendAnalysis.analyze(snapshot);
            var entry = new ArticleResearchPackage.TrendEntry(key, window, trend.path("points").asInt(),
                trend.path("verdict").asString(""), spec.path("metricKey").asString(""), spec.path("unit").asString(""),
                trend.toString());
            return ArticleResearchPackage.trend(ResearchRef.trend(key, window), title, entry, List.of(), at);
        }
        var data = new ArticleResearchPackage.DataEntry(key, fixture.path("retrievedAt").asString(""), window,
            spec.path("unit").asString(""), spec.path("metricKey").asString(""),
            snapshot.path("data_sha256").asString(""), "", snapshot.toString());
        return ArticleResearchPackage.dataset(ResearchRef.dataset(key, window), title, data, List.of(), at);
    }

    /** 评测冻结文件 → dataset/1：契约字段、facts 与哈希都走生产组装入口，测试不另造一份口径。 */
    private static JsonNode snapshot(JsonNode fixture) throws Exception {
        JsonNode spec = fixture.path("spec");
        List<String> columns = new ArrayList<>();
        spec.path("columns").forEach(c -> columns.add(c.asString("")));
        List<DatasetFacts.Row> rows = new ArrayList<>();
        for (JsonNode row : fixture.path("rows")) {
            List<Object> cells = new ArrayList<>();
            for (JsonNode cell : row) {
                cells.add(cell.isNumber() ? new BigDecimal(cell.asString()) : cell.asString(""));
            }
            rows.add(new DatasetFacts.Row(cells));
        }
        var built = new DatasetSnapshot.Spec(spec.path("sourceKey").asString(""), spec.path("sourceName").asString(""),
            spec.path("sourceUrl").asString(""), spec.path("metricKey").asString(""),
            spec.path("metricLabel").asString(""), spec.path("unit").asString(""), spec.path("precision").asInt(0),
            spec.path("cadence").asString(""), spec.path("shape").asString(""), columns);
        return JSON.readTree(DatasetSnapshot.build(built, rows, Instant.parse(fixture.path("retrievedAt").asString(""))));
    }

    private static void writeScores(Path out, List<Row> rows) throws Exception {
        StringBuilder csv = new StringBuilder("case_id,source_type,format,format_source,status,code,reason,"
            + "deterministic,editorial,combined,grade,pass,body_chars,paragraphs,seconds,title\n");
        for (Row r : rows) {
            csv.append(String.join(",", csv(r.id()), csv(r.sourceType()), csv(r.format()), csv(r.formatSource()),
                csv(r.status()), csv(r.code()), csv(r.reason()),
                csv(r.deterministic()), csv(r.editorial()), csv(r.combined()),
                csv(r.grade()), csv(r.pass()), csv(r.bodyChars()), csv(r.paragraphs()), csv(r.seconds()),
                csv(r.title()))).append('\n');
        }
        Files.writeString(out.resolve("scores.csv"), csv.toString(), StandardCharsets.UTF_8);
    }

    /**
     * 拒绝归因：同一错误码下，是结构分不够、编辑分不够、事实闸、配图不达标还是 must_fix。
     *
     * <p>这道拆分是评审要求的那张表——只看 {@code rejected} 计数会一直改提示词却不知道瓶颈在哪。
     * 输出到 {@code attribution.csv}，并打一行 {@code EVAL_ATTR} 方便直接从日志看。
     */
    private static void writeAttribution(Path out, List<Row> rows) throws Exception {
        StringBuilder csv = new StringBuilder("code,reason,count,cases\n");
        Map<String, List<String>> byReason = new LinkedHashMap<>();
        for (Row row : rows) {
            if ("pass".equals(row.status())) continue;
            String reason = attribution(row);
            byReason.computeIfAbsent(row.code() + "," + reason, k -> new ArrayList<>()).add(row.id());
        }
        List<Map.Entry<String, List<String>>> sorted = new ArrayList<>(byReason.entrySet());
        sorted.sort((left, right) -> Integer.compare(right.getValue().size(), left.getValue().size()));
        for (Map.Entry<String, List<String>> entry : sorted) {
            int comma = entry.getKey().indexOf(',');
            csv.append(String.join(",", csv(entry.getKey().substring(0, comma)),
                csv(entry.getKey().substring(comma + 1)), Integer.toString(entry.getValue().size()),
                csv(String.join(" ", entry.getValue())))).append('\n');
            System.out.println("EVAL_ATTR " + entry.getKey() + " count=" + entry.getValue().size()
                + " cases=" + String.join(" ", entry.getValue()));
        }
        Files.writeString(out.resolve("attribution.csv"), csv.toString(), StandardCharsets.UTF_8);
    }

    /**
     * 归因只做分类不做判断：分数构成决定「结构低 / 编辑低 / 都低」，事实与闸拒绝按原因文本分开。
     * 这一层错了，评审批次就会把瓶颈归到错误的闸上。
     */
    @Test
    void attributionSeparatesGateFromScoreComposition() {
        assertEquals("闸拒绝", attribution(row("rejected", "article_auto_quality", "", null, null)));
        assertEquals("事实闸", attribution(row("below_bar", "article_auto_quality", "事实未过", 90, 90)));
        assertEquals("结构分低", attribution(row("below_bar", "article_auto_quality", "综合 76", 70, 88)));
        assertEquals("编辑分低", attribution(row("below_bar", "article_auto_quality", "综合 76", 90, 70)));
        assertEquals("结构与编辑均低", attribution(row("below_bar", "article_auto_quality", "综合 60", 60, 60)));
        assertEquals("must_fix/其他", attribution(row("below_bar", "article_auto_quality", "综合 88", 88, 88)));
    }

    private static Row row(String status, String code, String reason, Integer deterministic, Integer editorial) {
        return new Row("x", "news", "standard", "selector", status, code, reason, deterministic, editorial,
            null, "", false, null, null, "", 0, null);
    }

    /** 归因键：有质量报告按分数构成归类，没有报告按错误码归类。 */
    private static String attribution(Row row) {
        if (!"below_bar".equals(row.status()) || row.deterministic() == null) return "闸拒绝";
        String reason = row.reason() == null ? "" : row.reason();
        if (reason.contains("事实")) return "事实闸";
        if (row.deterministic() < 78 && row.editorial() < 78) return "结构与编辑均低";
        if (row.deterministic() < 78) return "结构分低";
        if (row.editorial() < 78) return "编辑分低";
        return "must_fix/其他";
    }

    /** 质量报告里第一条具体原因：摘要 + 首条硬阻断、must_fix 或修复提示。 */
    private static String qualityReason(JsonNode report) {
        String summary = report.path("summary").asString("");
        for (String key : List.of("hard_violations", "must_fix", "repair_hints")) {
            JsonNode items = report.path(key);
            if (items.isArray() && !items.isEmpty()) {
                return brief(summary + "；" + items.get(0).asString(""));
            }
        }
        return brief(summary);
    }

    private static String brief(String value) {
        String text = value == null ? "" : value.strip().replaceAll("\\s+", " ");
        return text.length() > 200 ? text.substring(0, 200) : text;
    }

    /** 只把成稿发给评审：文件名是随机令牌、顺序打乱，映射与机器分单独存放。 */
    private static void writeBlind(Path out, List<EvalCase> cases, List<Row> rows) throws Exception {
        Map<String, String> references = new LinkedHashMap<>();
        cases.forEach(c -> references.put(c.id(), c.reference()));
        List<Row> drafted = new ArrayList<>(rows.stream()
            .filter(r -> r.markdown() != null && Files.isRegularFile(r.markdown()))
            .toList());
        Collections.shuffle(drafted, RANDOM);

        Path blind = out.resolve("blind");
        Files.createDirectories(blind);
        Set<String> used = new HashSet<>();
        StringBuilder map = new StringBuilder("token,case_id\n");
        StringBuilder review = new StringBuilder("token,reference,reviewer,click_intent,read_through,info_gain,notes\n");
        for (Row r : drafted) {
            String token;
            do {
                byte[] bytes = new byte[3];
                RANDOM.nextBytes(bytes);
                token = HexFormat.of().formatHex(bytes);
            } while (!used.add(token));
            Files.copy(r.markdown(), blind.resolve(token + ".md"));
            map.append(token).append(',').append(csv(r.id())).append('\n');
            review.append(token).append(',').append(csv(references.get(r.id()))).append(",,,,,\n");
        }
        Files.writeString(out.resolve("blind-map.csv"), map.toString(), StandardCharsets.UTF_8);
        Files.writeString(out.resolve("review.csv"), review.toString(), StandardCharsets.UTF_8);
    }

    private static List<EvalCase> loadCases(String override) throws Exception {
        List<String> lines;
        if (override != null && !override.isBlank()) {
            lines = Files.readAllLines(Path.of(override), StandardCharsets.UTF_8);
        } else {
            try (InputStream in = ArticleEvalBatchTest.class.getResourceAsStream(DEFAULT_CASES)) {
                assertNotNull(in, "缺少选题清单 " + DEFAULT_CASES);
                lines = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
            }
        }
        List<EvalCase> cases = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).strip();
            if (line.isEmpty()) continue;
            JsonNode n = JSON.readTree(line);
            EvalCase c = new EvalCase(text(n, "id"), text(n, "sourceType"), text(n, "title"), text(n, "url"),
                text(n, "selector"), text(n, "evidence"), text(n, "format"), text(n, "category"), text(n, "angle"),
                text(n, "reference"));
            String where = "选题清单第 " + (i + 1) + " 行";
            if (c.id() == null || c.sourceType() == null || c.title() == null) {
                throw new IllegalArgumentException(where + "：id、sourceType、title 必填");
            }
            if (!ids.add(c.id())) throw new IllegalArgumentException(where + "：id 重复 " + c.id());
            if (!c.sourceType().equals(SourceType.normalize(c.sourceType()))) {
                throw new IllegalArgumentException(where + "：sourceType 必须是规范取值 " + c.sourceType());
            }
            if (SourceType.isNews(c.sourceType())
                && (c.url() == null || !c.url().startsWith("https://") || c.selector() == null)) {
                throw new IllegalArgumentException(where + "：news 选题必须有 https 正文地址与正文选择器");
            }
            if (!SourceType.isNews(c.sourceType())
                && (c.evidence() == null || ArticleEvalBatchTest.class.getResource("/article-eval/" + c.evidence()) == null)) {
                throw new IllegalArgumentException(where + "：非新闻选题必须指向已冻结的证据文件 evidence/<id>.json");
            }
            cases.add(c);
        }
        return cases;
    }

    private static List<EvalCase> selected(List<EvalCase> cases, String only) {
        if (only == null || only.isBlank()) return cases;
        Set<String> ids = new HashSet<>(Arrays.stream(only.split(",")).map(String::strip).toList());
        return cases.stream().filter(c -> ids.contains(c.id())).toList();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull()) return null;
        String text = value.asString("").strip();
        return text.isEmpty() ? null : text;
    }

    private static String pretty(JsonNode node) {
        return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(node);
    }

    private static long seconds(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000_000L;
    }

    private static String csv(Object value) {
        if (value == null) return "";
        String text = value.toString();
        if (text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")) {
            return '"' + text.replace("\"", "\"\"") + '"';
        }
        return text;
    }

    /**
     * 选题清单一行。新闻题给 {@code url} + {@code selector}；非新闻题给 {@code evidence}（相对 article-eval/ 的冻结证据，
     * 由 {@code script/article-eval-freeze.py} 生成）。{@code reference} 只给评审对照，不进生成输入。
     */
    private record EvalCase(String id, String sourceType, String title, String url, String selector, String evidence,
                            String format, String category, String angle, String reference) { }

    /**
     * 一题的跑批结果。
     *
     * <p>{@code reason} 是拒绝归因：拒稿时是闸给的第一条具体原因，未过线时是质量分摘要与首条阻断项。
     * 只看 {@code code} 无法区分「编辑分低」「配图数量不对」「事实闸拒」，归因必须落在这一列。
     */
    private record Row(String id, String sourceType, String format, String formatSource, String status, String code,
                       String reason, Integer deterministic, Integer editorial, Integer combined, String grade,
                       Boolean pass, Integer bodyChars, Integer paragraphs, String title, long seconds,
                       Path markdown) {
        static Row unscored(EvalCase c, String format, String formatSource, String status, String code,
                            String reason, long seconds) {
            return new Row(c.id(), c.sourceType(), format, formatSource, status, code, reason,
                null, null, null, null, null, null, null, c.title(), seconds, null);
        }
    }
}
