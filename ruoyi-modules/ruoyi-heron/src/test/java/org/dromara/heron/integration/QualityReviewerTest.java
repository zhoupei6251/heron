package org.dromara.heron.integration;

import com.sun.net.httpserver.HttpServer;
import org.dromara.heron.domain.CreativeContracts.QualityFinding;
import org.dromara.heron.domain.CreativeContracts.QualityReport;
import org.dromara.heron.domain.CreativeContracts.ReviewFrame;
import org.dromara.heron.domain.CreativeContracts.Verdict;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.video.evidence.dataset.DatasetVisualFocus;
import org.dromara.heron.kernel.support.ProductionUsageService;
import org.dromara.heron.video.quality.QualityCriteria;
import org.dromara.heron.video.quality.QualityReviewer;
import org.dromara.heron.video.quality.ObjectiveVisualChecks;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.dromara.system.api.ConfigService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;

/** L3 审稿全流程：机器判客观、模型判主观、模型不可用时客观部分照常落库。 */
@DisplayName("L3 审稿：报告产出")
class QualityReviewerTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 桩模型：按 stage 返回预置内容。 */
    private static final class StubModel extends OpenAiModelClient {
        private final String reply;

        StubModel(String reply) {
            super(null, null, null);
            this.reply = reply;
        }

        @Override
        public String chat(ProductionRunVo run, String stage, String systemPrompt, String userPrompt) {
            return reply;
        }

        @Override
        public String modelName() {
            return "test-model";
        }
    }

    /** reflect 桩模型：记录一次调用，用来断言只诊断一次、没看图时不带联络表。 */
    private static final class ReflectModel extends OpenAiModelClient {
        private final String reply;
        private final boolean visionConfigured;
        String stage;
        String systemPrompt;
        String userPrompt;
        String visualModel;
        boolean sheetAttached;
        int calls;

        ReflectModel(String reply) {
            this(reply, false);
        }

        ReflectModel(String reply, boolean visionConfigured) {
            super(null, null, null);
            this.reply = reply;
            this.visionConfigured = visionConfigured;
        }

        @Override
        public String chat(ProductionRunVo run, String stage, String systemPrompt, String userPrompt) {
            calls++;
            this.stage = stage;
            this.systemPrompt = systemPrompt;
            this.userPrompt = userPrompt;
            return reply;
        }

        @Override
        public String visionReviewModel() {
            return visionConfigured ? "vision-test" : null;
        }

        @Override
        public String chatWithContactSheet(ProductionRunVo run, String stage, String visualModel,
                                           String systemPrompt, String userPrompt, byte[] png) {
            calls++;
            this.stage = stage;
            this.systemPrompt = systemPrompt;
            this.userPrompt = userPrompt;
            this.visualModel = visualModel;
            this.sheetAttached = true;
            return reply;
        }

        @Override
        public String modelName() {
            return "test-model";
        }
    }

    private static JsonNode dataset() {
        return JSON.readTree("""
            {"facts": {"last": {"date": "2026-11-10", "value": 120.0},
              "change": 20.0, "change_pct": 20.0,
              "max": {"date": "2026-11-10", "value": 120.0}}}
            """);
    }

    private static JsonNode script() {
        return JSON.readTree("""
            {"title": "金价创新高", "chart": "line",
             "scenes": [
               {"lead": "金价站上关键位", "body": "最新收于 {{facts.last.value}} 美元。", "duration_s": 10},
               {"lead": "较区间起点走高", "body": "涨幅 {{facts.change_pct}}%。", "duration_s": 10},
               {"lead": "创下阶段高点", "body": "区间最高 {{facts.max.value}} 美元。", "duration_s": 10}],
             "closing": "下周值得盯住这个位置。"}
            """);
    }

    private static JsonNode checks() {
        return JSON.readTree("""
            [
              {"gate": "subtitles", "passed": true, "reason": "覆盖",
               "measured": {"audioMs": 30000, "cues": 12,
                 "scene1StartMs": 0, "scene1EndMs": 8000,
                 "scene2StartMs": 8000, "scene2EndMs": 16000,
                 "scene3StartMs": 16000, "scene3EndMs": 24000,
                 "closingStartMs": 24000, "closingEndMs": 30000}},
              {"gate": "visual", "passed": true, "reason": "版式通过",
               "measured": {"blankFrames": 0, "checkErrors": 0, "checkWarnings": 0}}
            ]
            """);
    }

    private static QualityCriteria.Context ctx() {
        Map<Integer, DatasetVisualFocus.Focus> focus = new LinkedHashMap<>();
        JsonNode scenes = script().path("scenes");
        for (int index = 0; index < scenes.size(); index++) {
            focus.put(index + 1, DatasetVisualFocus.forScene(scenes.get(index), dataset()));
        }
        return new QualityCriteria.Context(1900000000000000001L, "final", script(), dataset(), checks(), null, focus);
    }

    private static ProductionRunVo run() {
        return new ProductionRunVo(1L, ProductionBizType.news_explainer, 1L,
            1900000000000000001L, 1, "token", "{}");
    }

    private static final String MODEL_REPLY = """
        {"criteria":[
          {"id":"peak_focus","verdict":"pass","class":"subjective","confidence":"medium",
           "machineVerifiable":false,"severity":"none","repairable":false,
           "evidence":[{"locator":"focus[scene2].mode","quote":"change"}],
           "reason":"第二段用变化量开场，是全片唯一承载强信号的段落。"},
          {"id":"pacing_variation","verdict":"minor","class":"subjective","confidence":"medium",
           "machineVerifiable":false,"severity":"minor","repairable":true,
           "evidence":[{"locator":"focus[scene1].mode","quote":"latest"}],
           "reason":"三段等长，节奏偏平。"}
        ]}
        """;

    @Test
    @DisplayName("十条判据一条不少，客观与主观分层")
    void reportCarriesAllTenCriteria() {
        String json = new QualityReviewer(new StubModel(MODEL_REPLY)).review(run(), ctx());
        JsonNode report = JSON.readTree(json);

        assertEquals("quality-review/1", report.path("schemaVersion").asString());
        assertEquals(10, report.path("criteria").size());
        assertEquals(7, report.path("summary").path("objectiveVerified").asInt());
        assertEquals(2, report.path("summary").path("subjectiveVerified").asInt());
    }

    @Test
    void visualModelReceivesActualSheetAndItsAdviceReachesTheExistingReport(@TempDir Path work) throws Exception {
        Path contact = work.resolve("contact.png");
        assertTrue(ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "png", contact.toFile()));
        var response = JSON.readTree(MODEL_REPLY).deepCopy();
        ((tools.jackson.databind.node.ObjectNode) response).set("visualCraft", JSON.readTree("""
            {"verdict":"needs_review","findings":[{"tile":2,"issue":"单位挤进字幕","fix":"把单位移到主数字旁"}]}
            """));
        byte[] reply = JSON.writeValueAsBytes(Map.of("choices", List.of(Map.of("message", Map.of("content", response.toString())))));
        AtomicReference<JsonNode> request = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            try (exchange) {
                request.set(JSON.readTree(exchange.getRequestBody()));
                exchange.sendResponseHeaders(200, reply.length);
                exchange.getResponseBody().write(reply);
            }
        });
        server.start();
        try {
            var environment = new MockEnvironment()
                .withProperty("heron.model.base-url", "http://127.0.0.1:" + server.getAddress().getPort())
                .withProperty("heron.model.name", "text-test")
                .withProperty("heron.model.quality-vision-name", "vision-test")
                .withProperty("heron.model.api-key", "test-key");
            var usage = mock(ProductionUsageService.class);
            var reviewer = new QualityReviewer(new OpenAiModelClient(mock(ConfigService.class), environment, usage));
            JsonNode report = JSON.readTree(reviewer.review(run(), ctx(), contact, 6, "data-board"));
            assertEquals("vision-test", request.get().path("model").asString());
            var content = request.get().path("messages").path(1).path("content");
            assertTrue(content.path(0).path("text").asString().contains("facts.last.value = 120.0"));
            assertTrue(content.path(1).path("image_url").path("url").asString().startsWith("data:image/png;base64,iVBOR"));
            assertEquals(6, report.path("screenshot").path("frames").asInt());
            assertTrue(report.path("screenshot").path("reason").asString().contains("联络表第 2 格：单位挤进字幕"));
            assertEquals(10, report.path("criteria").size());
            verify(usage).start(eq(run()), eq("quality-review"), anyString(), eq("127.0.0.1"), eq("vision-test"));

            environment.setProperty("heron.model.quality-vision-name", "");
            JsonNode textOnly = JSON.readTree(reviewer.review(run(), ctx(), contact, 6, "data-board"));
            assertTrue(request.get().path("messages").path(1).path("content").isString());
            assertEquals(0, textOnly.path("screenshot").path("frames").asInt());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void outOfRangeGridReferenceCannotBecomeVisualAdvice() {
        assertNull(QualityReviewer.visualFeedback(JSON.readTree("""
            {"verdict":"needs_review","findings":[{"tile":7,"issue":"单位不可读","fix":"放大单位"}]}
            """), 6));
        assertNull(QualityReviewer.visualFeedback(JSON.readTree("""
            {"verdict":"pass","findings":[]}
            """), 6));
    }

    @Test
    @DisplayName("模型给的客观条目一律丢弃")
    void modelObjectiveEntriesAreDropped() {
        String reply = """
            {"criteria":[
              {"id":"peak_focus","verdict":"pass","class":"subjective","confidence":"medium",
               "machineVerifiable":false,"severity":"none","repairable":false,
               "evidence":[{"locator":"focus[scene2].mode","quote":"change"}],"reason":"主观判断"},
              {"id":"pacing_variation","verdict":"pass","class":"objective","confidence":"high",
               "machineVerifiable":true,"severity":"none","repairable":false,
               "evidence":[{"locator":"focus[scene1].mode","quote":"latest"}],"reason":"模型冒充客观"}
            ]}
            """;
        String json = new QualityReviewer(new StubModel(reply)).review(run(), ctx());
        JsonNode report = JSON.readTree(json);

        JsonNode pacing = null;
        for (JsonNode item : report.path("criteria")) {
            if ("pacing_variation".equals(item.path("id").asString())) {
                pacing = item;
            }
        }
        assertFalse("objective".equals(pacing.path("class").asString()),
            "客观结论只能由代码给出，模型写了也要被丢弃");
    }

    @Test
    @DisplayName("模型给的 blocker 一律丢弃")
    void modelBlockerIsDropped() {
        String reply = """
            {"criteria":[
              {"id":"peak_focus","verdict":"fail","class":"subjective","confidence":"medium",
               "machineVerifiable":false,"severity":"blocker","repairable":false,
               "evidence":[{"locator":"focus[scene2].mode","quote":"change"}],"reason":"主观阻断"},
              {"id":"pacing_variation","verdict":"minor","class":"subjective","confidence":"medium",
               "machineVerifiable":false,"severity":"minor","repairable":true,
               "evidence":[{"locator":"focus[scene1].mode","quote":"latest"}],"reason":"节奏偏平"}
            ]}
            """;
        String json = new QualityReviewer(new StubModel(reply)).review(run(), ctx());
        JsonNode report = JSON.readTree(json);

        for (JsonNode item : report.path("criteria")) {
            assertFalse("blocker".equals(item.path("severity").asString()),
                "主观意见不得升级成阻断：" + item.path("id").asString());
        }
    }

    @Test
    @DisplayName("模型输出不是 JSON 时客观部分照常落库")
    void brokenModelOutputKeepsObjectivePart() {
        String json = new QualityReviewer(new StubModel("这不是 JSON")).review(run(), ctx());
        JsonNode report = JSON.readTree(json);

        assertEquals(10, report.path("criteria").size(), "十条判据一条都不能少");
        assertTrue(report.path("notes").toString().contains("model_output_invalid"), report.path("notes").toString());
        assertEquals(7, report.path("summary").path("objectiveVerified").asInt());
    }

    @Test
    @DisplayName("模型没给的判据落 unknown，不猜")
    void missingModelEntryBecomesUnknown() {
        String reply = """
            {"criteria":[
              {"id":"peak_focus","verdict":"pass","class":"subjective","confidence":"medium",
               "machineVerifiable":false,"severity":"none","repairable":false,
               "evidence":[{"locator":"focus[scene2].mode","quote":"change"}],"reason":"主观判断"}
            ]}
            """;
        String json = new QualityReviewer(new StubModel(reply)).review(run(), ctx());
        JsonNode report = JSON.readTree(json);

        for (JsonNode item : report.path("criteria")) {
            if ("pacing_variation".equals(item.path("id").asString())) {
                assertEquals("unknown", item.path("verdict").asString());
                assertEquals("hypothesis", item.path("class").asString());
            }
        }
    }

    @Test
    @DisplayName("报告里没有总分，只有分类计数")
    void reportHasNoTotalScore() {
        String json = new QualityReviewer(new StubModel(MODEL_REPLY)).review(run(), ctx());
        JsonNode report = JSON.readTree(json);

        List<String> fields = report.path("summary").propertyNames().stream().toList();
        assertFalse(fields.contains("totalScore"), fields.toString());
        assertFalse(fields.contains("score"), fields.toString());
        assertEquals(10, report.path("summary").path("pass").asInt() + report.path("summary").path("minor").asInt()
            + report.path("summary").path("fail").asInt() + report.path("summary").path("unknown").asInt());
    }

    @Test
    @DisplayName("配乐因响度超标被去掉时，报告里要看得见")
    void bgmDroppedIsRecordedInReport() {
        String json = new QualityReviewer(new StubModel(MODEL_REPLY)).review(run(), ctxWithBgmDropped());
        JsonNode report = JSON.readTree(json);

        assertTrue(report.path("notes").toString().contains("audio_bgm_dropped"), report.path("notes").toString());
    }

    @Test
    @DisplayName("没有去掉配乐时不写这条备注")
    void bgmDroppedIsNotRecordedWhenNormal() {
        String json = new QualityReviewer(new StubModel(MODEL_REPLY)).review(run(), ctx());
        JsonNode report = JSON.readTree(json);

        assertFalse(report.path("notes").toString().contains("audio_bgm_dropped"),
            report.path("notes").toString());
    }

    @Test
    @DisplayName("reflect 只调用一次模型，返回点名镜头、失败维度与修法方向")
    void reflectReturnsCompactDiagnosisInOneModelCall() {
        var model = new ReflectModel(REFLECT_REPLY);
        var reflection = new QualityReviewer(model).reflect(run(), "shot-group", repairReport(), null);

        assertEquals(List.of("s2"), reflection.targetShotIds());
        assertEquals(List.of("visualEvent"), reflection.failedDimensions().get("s2"));
        assertTrue(reflection.rootCause().contains("主体停在原位"), reflection.rootCause());
        assertTrue(reflection.repairDirection().contains("GROW"), reflection.repairDirection());
        assertEquals(List.of("actions", "composition"), reflection.allowedFields());
        assertEquals("quality-reflect", model.stage);
        assertEquals(1, model.calls, "reflect 只做一次模型调用");
        assertTrue(model.userPrompt.contains("repairTargets=[s2]"), model.userPrompt);
        assertTrue(model.userPrompt.contains("允许诊断的镜头"), model.userPrompt);
    }

    @Test
    @DisplayName("reflect 不替评委判过：PASS 报告直接拒绝且不调模型")
    void reflectRefusesPassReportsWithoutCallingTheModel() {
        var model = new ReflectModel(REFLECT_REPLY);
        var pass = new QualityReport("g2", "shot-group", Verdict.PASS, 85.0,
            List.of(), List.of(), List.of(new ReviewFrame("s2", 12_500)),
            Map.of("visualEvent", 85, "composition", 84, "continuity", 82, "pacing", 83));
        assertThrows(IllegalArgumentException.class,
            () -> new QualityReviewer(model).reflect(run(), "shot-group", pass, null));
        assertNull(model.stage, "PASS 不该触发返修诊断");
    }

    @Test
    void reflectRejectsDiagnosisOutsideTheNamedTargetsOrDimensions() {
        // 点名了报告里没有的镜头。
        assertThrows(IllegalArgumentException.class, () -> new QualityReviewer(
            new ReflectModel(REFLECT_REPLY.replace("\"s2\"", "\"s9\"")))
            .reflect(run(), "shot-group", repairReport(), null));
        // 某个 target 没有 failedDimensions。
        assertThrows(IllegalArgumentException.class, () -> new QualityReviewer(new ReflectModel("""
            {"targetShotIds":["s2"],"failedDimensions":{},"rootCause":"根因",
             "repairDirection":"改法","allowedFields":[]}
            """)).reflect(run(), "shot-group", repairReport(), null));
        // 维度不在四项之内。
        assertThrows(IllegalArgumentException.class, () -> new QualityReviewer(
            new ReflectModel(REFLECT_REPLY.replace("[\"visualEvent\"]", "[\"colors\"]")))
            .reflect(run(), "shot-group", repairReport(), null));
        // 想改证据引用等不允许动的字段。
        assertThrows(IllegalArgumentException.class, () -> new QualityReviewer(
            new ReflectModel(REFLECT_REPLY.replace("[\"actions\",\"composition\"]", "[\"evidenceRefs\"]")))
            .reflect(run(), "shot-group", repairReport(), null));
    }

    @Test
    void reflectUsesTheContactSheetWhenVisionIsConfigured(@TempDir Path work) throws Exception {
        Path sheet = work.resolve("sheet.png");
        Files.writeString(sheet, "png");
        var model = new ReflectModel(REFLECT_REPLY, true);
        var reflection = new QualityReviewer(model).reflect(run(), "shot-group", repairReport(), sheet);

        assertTrue(model.sheetAttached, "配置视觉模型时应把联络表一起送去诊断");
        assertEquals("vision-test", model.visualModel);
        assertEquals("quality-reflect", model.stage);
        assertEquals(List.of("s2"), reflection.targetShotIds());
    }

    @Test
    @DisplayName("黑帧先被客观检查拦住，不再消耗视觉模型")
    void objectiveFailureShortCircuitsVisualReview(@TempDir Path work) throws Exception {
        Path frame = work.resolve("black.png");
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
        ImageIO.write(image, "png", frame.toFile());
        ObjectiveVisualChecks.ShotEvidence evidence = ObjectiveVisualChecks.ShotEvidence.builder("s1")
            .frame(frame)
            .build();

        String review = new QualityReviewer(new StubModel("{}"))
            .reviewShotFrame(run(), "s1", "演示", "", frame, evidence);

        assertTrue(review.contains("needs_review"));
        assertTrue(review.contains("freeze_or_black"));
    }

    private static final String REFLECT_REPLY = """
        {"targetShotIds":["s2"],"failedDimensions":{"s2":["visualEvent"]},
         "rootCause":"主体停在原位，没有发生能解释知识的变化",
         "repairDirection":"在刻度推进时让主体 GROW，最后一个变化落在片尾前 1 秒",
         "allowedFields":["actions","composition"]}
        """;

    /** 一份已判 REPAIR 的镜头组报告，供 reflect 只吃报告、不重新判。 */
    private static QualityReport repairReport() {
        return new QualityReport("g2", "shot-group", Verdict.REPAIR, 72.5,
            List.of(new QualityFinding("creative_visual", "MAJOR",
                "s2｜看到：主体停在原位｜改成：让主体发生 GROW｜保留：世界与母题", "s2", "group-2.png")),
            List.of("s2"), List.of(new ReviewFrame("s2", 12_500)),
            Map.of("visualEvent", 55, "composition", 82, "continuity", 81, "pacing", 76));
    }

    /** 带 audio_mix 闸的上下文：闸里说配乐被去掉，报告就该记一条。 */
    private static QualityCriteria.Context ctxWithBgmDropped() {
        JsonNode checks = JSON.readTree("""
            [{"gate":"audio_mix","inputLocator":"final.mp4:loudness","passed":true,
              "reason":"配乐导致响度超标，去掉配乐重混后达标","measured":{"bgmDropped":true}},
             {"gate":"subtitles","passed":true,"reason":"覆盖",
              "measured":{"scene1StartMs":0,"scene2EndMs":16000,"closingStartMs":24000,"closingEndMs":30000}}]
            """);
        Map<Integer, DatasetVisualFocus.Focus> focus = new LinkedHashMap<>();
        JsonNode scenes = script().path("scenes");
        for (int index = 0; index < scenes.size(); index++) {
            focus.put(index + 1, DatasetVisualFocus.forScene(scenes.get(index), dataset()));
        }
        return new QualityCriteria.Context(1900000000000000001L, "final", script(), dataset(), checks, null, focus);
    }
}
