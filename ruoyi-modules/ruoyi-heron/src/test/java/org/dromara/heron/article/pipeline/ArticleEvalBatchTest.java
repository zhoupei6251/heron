package org.dromara.heron.article.pipeline;

import org.dromara.heron.api.contract.NewsArticleBody;
import org.dromara.heron.article.image.ArticleImageSources;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.dromara.heron.article.quality.ArticleFormatSelector;
import org.dromara.heron.article.quality.ArticleQualityGate;
import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.intake.research.SourceType;
import org.dromara.heron.intake.source.ApacheNewsTransport;
import org.dromara.heron.intake.source.NewsSourceFetcher;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.dromara.heron.kernel.support.ProductionUsageService;
import org.dromara.system.api.ConfigService;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.LocalDateTime;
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
 * {@code blocked}（来源类型尚无写作证据闸，待 P1）。都是基线数据，不算失败；
 * 只有非业务异常记为 {@code error}，全部写完产物后让本测试失败。</p>
 */
class ArticleEvalBatchTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String DEFAULT_CASES = "/article-eval/topics.jsonl";
    private static final String PROVIDER = "openverse";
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
        try (ApacheNewsTransport transport = new ApacheNewsTransport()) {
            OpenAiModelClient llm = new OpenAiModelClient(config, spring, mock(ProductionUsageService.class));
            ArticleImageSources images = new ArticleImageSources(transport, "", "");
            ArticleAutoContent content = new ArticleAutoContent(llm, images);

            HeronNewsProperties properties = new HeronNewsProperties();
            properties.setAllowedHosts(cases.stream()
                .filter(c -> SourceType.isNews(c.sourceType()))
                .map(c -> URI.create(c.url()).getHost())
                .distinct()
                .toList());
            NewsSourceFetcher fetcher = new NewsSourceFetcher(transport, transport, properties);

            for (EvalCase c : cases) {
                Row row = runCase(c, content, images, fetcher, out.resolve("cases"));
                rows.add(row);
                System.out.println("EVAL " + c.id() + " status=" + row.status() + " code=" + row.code()
                    + " combined=" + row.combined() + " seconds=" + row.seconds());
            }
        }

        writeScores(out, rows);
        writeBlind(out, cases, rows);
        System.out.println("EVAL_OUT=" + out);
        System.out.println("发给评审：blind/ 与 review.csv；不要发 scores.csv、blind-map.csv、cases/");

        List<String> errors = rows.stream().filter(r -> "error".equals(r.status())).map(Row::id).toList();
        assertTrue(errors.isEmpty(), "以下选题因非业务异常失败，原因见 cases/<id>/error.txt：" + errors);
    }

    private static Row runCase(EvalCase c, ArticleAutoContent content, ArticleImageSources images,
                               NewsSourceFetcher fetcher, Path casesDir) throws Exception {
        boolean explicit = c.format() != null;
        String formatId = explicit ? c.format() : ArticleFormatSelector.select(c.title(), c.category(), c.angle());
        String formatSource = explicit ? "explicit" : "selector";
        if (!SourceType.isNews(c.sourceType())) {
            // 与 ArticleAutoContent 研究包入口的拒绝口径一致：非新闻来源的写作证据闸尚未落地（P1）。
            return Row.unscored(c, formatId, formatSource, "blocked",
                "article_auto_source_unsupported:" + c.sourceType(), 0);
        }
        Path dir = casesDir.resolve(c.id());
        Files.createDirectories(dir);
        long started = System.nanoTime();
        try {
            ArticleFormatProfile format = ArticleFormatProfile.resolve(formatId);
            NewsArticleBody body = fetcher.fetchArticle(URI.create(c.url()), true,
                ArticleAutoRunner.ARTICLE_MAX_HTML_CODE_POINTS);
            String source = content.source(body, c.selector());
            ArticleAutoContent.PlanStage planned = content.planStage(c.title(), source, null, null, null, format);
            JsonNode draft = content.draftStage(c.title(), body, planned);
            var offers = content.visualStage(draft, PROVIDER);
            ArticleAutoContent.Result result = content.auditStage(c.title(), body, planned, draft, offers,
                PROVIDER, List.of(source));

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
                scores.path("deterministic").asInt(), scores.path("editorial").asInt(), scores.path("combined").asInt(),
                scores.path("grade").asString(""), pass, chars, paragraphs.size(),
                result.article().path("title").asString(""), seconds(started), bundle.resolve("article.md"));
        } catch (HeronBusinessException e) {
            Files.writeString(dir.resolve("error.txt"), e.getCode() + "\n" + e.getMessage() + "\n", StandardCharsets.UTF_8);
            return Row.unscored(c, formatId, formatSource, "rejected", e.getCode(), seconds(started));
        } catch (Exception e) {
            StringWriter trace = new StringWriter();
            e.printStackTrace(new PrintWriter(trace));
            Files.writeString(dir.resolve("error.txt"), trace.toString(), StandardCharsets.UTF_8);
            return Row.unscored(c, formatId, formatSource, "error", e.getClass().getSimpleName(), seconds(started));
        }
    }

    private static void writeScores(Path out, List<Row> rows) throws Exception {
        StringBuilder csv = new StringBuilder("case_id,source_type,format,format_source,status,code,"
            + "deterministic,editorial,combined,grade,pass,body_chars,paragraphs,seconds,title\n");
        for (Row r : rows) {
            csv.append(String.join(",", csv(r.id()), csv(r.sourceType()), csv(r.format()), csv(r.formatSource()),
                csv(r.status()), csv(r.code()), csv(r.deterministic()), csv(r.editorial()), csv(r.combined()),
                csv(r.grade()), csv(r.pass()), csv(r.bodyChars()), csv(r.paragraphs()), csv(r.seconds()),
                csv(r.title()))).append('\n');
        }
        Files.writeString(out.resolve("scores.csv"), csv.toString(), StandardCharsets.UTF_8);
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

    private record Row(String id, String sourceType, String format, String formatSource, String status, String code,
                       Integer deterministic, Integer editorial, Integer combined, String grade, Boolean pass,
                       Integer bodyChars, Integer paragraphs, String title, long seconds, Path markdown) {
        static Row unscored(EvalCase c, String format, String formatSource, String status, String code, long seconds) {
            return new Row(c.id(), c.sourceType(), format, formatSource, status, code,
                null, null, null, null, null, null, null, c.title(), seconds, null);
        }
    }
}
