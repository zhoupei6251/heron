package org.dromara.heron.video.pipeline;

import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronVideoVersion;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionArtifactVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import org.dromara.heron.kernel.support.PublishGateChecks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** HUMAN_REVIEW 冻结交付与发布门禁：只接受完整技术报告，不把人工待审当视觉 PASS。 */
class HumanReviewDeliveryRegressionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir Path dataRoot;

    @BeforeAll
    static void initializeJsonContext() {
        var context = new org.springframework.context.support.GenericApplicationContext();
        context.registerBean(JsonMapper.class, () -> JSON);
        context.refresh();
        new org.dromara.common.core.utils.SpringUtils().setApplicationContext(context);
    }

    @Test
    void acceptsHumanReviewDeliveryWithCompleteTechnicalReport() throws Exception {
        Fixture fixture = fixture();
        JsonNode report = fixture.domain.creativeDelivery(List.of(fixture.video, fixture.creative));
        assertEquals("HUMAN_REVIEW", report.path("reviewMode").asString());
        assertEquals("HUMAN_REVIEW", report.path("finalReview").path("body").path("verdict").asString());
        assertTrue(report.path("technicalReview").path("passed").asBoolean());
    }

    @Test
    void refusesHumanReviewDeliveryClaimingVisualPassOrMissingTechnicalChecks() throws Exception {
        Fixture fakePass = fixture("PASS", false);
        var fakeError = assertThrows(HeronBusinessException.class,
            () -> fakePass.domain.creativeDelivery(List.of(fakePass.video, fakePass.creative)));
        assertEquals("news_creative_delivery_invalid", fakeError.getCode());

        Fixture missingCheck = fixture("HUMAN_REVIEW", false);
        var missingError = assertThrows(HeronBusinessException.class,
            () -> missingCheck.domain.creativeDelivery(List.of(missingCheck.video, missingCheck.creative)));
        assertEquals("news_creative_delivery_invalid", missingError.getCode());
    }

    @Test
    void humanQualityReportPassesHumanGateButFailsVisualAutoGate() throws Exception {
        Path finalFile = Files.writeString(dataRoot.resolve("final.mp4"), "video");
        Path sheet = Files.writeString(dataRoot.resolve("contact.png"), "sheet");
        JsonNode probe = JSON.readTree("""
            {"format":{"duration":"60.000"},"streams":[
              {"codec_type":"video","codec_name":"h264","width":1080,"height":1920,"r_frame_rate":"30/1"},
              {"codec_type":"audio","codec_name":"aac"}]}
            """);
        JsonNode technical = HumanReviewTechnicalCheck.evaluate(probe,
            List.of(new org.dromara.heron.api.contract.ProductionGate("video_signal", "final.mp4:vf", "ok",
                java.util.Map.of("blackSpans", 0, "longestBlackSeconds", 0, "freezeSpanCount", 0,
                    "longestFreezeSeconds", 0), true)),
            finalFile, sheet, 1080, 1920, 60.0, 60_000);
        String quality = HumanReviewTechnicalCheck.qualityReport(technical, 6, "contact.png");

        assertDoesNotThrow(() -> PublishGateChecks.checkHumanReviewTechnical(quality));
        var autoError = assertThrows(HeronBusinessException.class, () -> PublishGateChecks.checkVisualPass(quality));
        assertEquals("visual_review_required", autoError.getCode());

        ObjectNode missing = (ObjectNode) JSON.readTree(quality);
        ((ArrayNode) missing.path("technicalReview").path("checks")).remove(0);
        var broken = assertThrows(HeronBusinessException.class,
            () -> PublishGateChecks.checkHumanReviewTechnical(missing.toString()));
        assertEquals("human_review_technical_failed", broken.getCode());
    }

    @Test
    void detectsHumanReviewFromFrozenVersionInput() {
        HeronVideoVersion version = new HeronVideoVersion();
        version.setInputSnapshot("{\"creativeMode\":\"vibe-knowledge/1\",\"reviewMode\":\"HUMAN_REVIEW\"}");
        assertTrue(VideoProductionDomain.humanReview(version));
        version.setInputSnapshot("{\"creativeMode\":\"vibe-knowledge/1\"}");
        assertFalse(VideoProductionDomain.humanReview(version));
    }

    private Fixture fixture() throws Exception {
        return fixture("HUMAN_REVIEW", true);
    }

    private Fixture fixture(String verdict, boolean completeTechnical) throws Exception {
        var properties = new HeronProductionProperties();
        properties.setDataRoot(dataRoot);
        var service = new ProductionArtifactService(properties, null);
        var domain = new VideoProductionDomain(null, null, null, null, null, null, null, service, properties, null);
        var run = new ProductionRunVo(1, ProductionBizType.knowledge_explainer, 2, 3, 1, UUID.randomUUID().toString(), "{}");
        String videoSha = DigestUtil.sha256Hex("fixture video bytes");
        var video = new ProductionArtifactVo("clip", "mp4", "fixture", 19, videoSha, "video/mp4");

        ObjectNode tech = JSON.createObjectNode();
        tech.put("schemaVersion", HumanReviewTechnicalCheck.SCHEMA);
        tech.put("reviewMode", "HUMAN_REVIEW");
        tech.put("passed", true);
        tech.put("visualReviewRan", false);
        tech.put("humanReviewRequired", true);
        ArrayNode checks = tech.putArray("checks");
        List<String> ids = completeTechnical ? HumanReviewTechnicalCheck.REQUIRED_CHECKS
            : HumanReviewTechnicalCheck.REQUIRED_CHECKS.subList(0, HumanReviewTechnicalCheck.REQUIRED_CHECKS.size() - 1);
        for (String id : ids) {
            checks.addObject().put("id", id).put("passed", true).put("reason", "ok");
        }
        tech.putArray("blocking");

        ObjectNode creative = JSON.createObjectNode();
        creative.put("schemaVersion", 1);
        creative.put("status", "CREATION_COMPLETE");
        creative.put("reviewMode", "HUMAN_REVIEW");
        creative.put("mediaPublishEligible", false);
        creative.putArray("scenes");
        creative.putArray("reviews");
        ObjectNode plan = creative.putObject("plan");
        plan.putObject("direction").putObject("creative").putObject("body");
        plan.putObject("visual").putObject("body");
        plan.putObject("music").putObject("body").put("useScope", "preview-only");
        plan.putObject("storyboard").putObject("body").putArray("shots");
        creative.set("technicalReview", tech);
        ObjectNode finalReview = creative.putObject("finalReview");
        finalReview.put("inputHash", DigestUtil.sha256Hex(videoSha));
        ObjectNode body = finalReview.putObject("body");
        body.put("verdict", verdict);
        body.putArray("findings");

        Path file = service.prepareWorkDirectory(run).resolve("creative.json");
        Files.writeString(file, creative.toString());
        ProductionArtifactVo artifact = service.finalizeFile(run, "creative", file, "application/json");
        return new Fixture(domain, video, artifact);
    }

    private record Fixture(VideoProductionDomain domain, ProductionArtifactVo video, ProductionArtifactVo creative) {
    }
}
