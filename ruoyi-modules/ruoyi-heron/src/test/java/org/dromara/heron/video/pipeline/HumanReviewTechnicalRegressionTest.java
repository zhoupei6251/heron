package org.dromara.heron.video.pipeline;

import org.dromara.heron.api.contract.ProductionGate;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 确定性技术审片：ffprobe、分辨率、音轨、时长、视频信号与时间线对账。 */
class HumanReviewTechnicalRegressionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PROBE = """
        {"format":{"duration":"60.000"},"streams":[
          {"codec_type":"video","codec_name":"h264","width":1080,"height":1920,"r_frame_rate":"30/1"},
          {"codec_type":"audio","codec_name":"aac"}
        ]}
        """;

    @TempDir Path temp;

    @Test
    void passesWhenAllDeterministicChecksHold() throws Exception {
        Path finalFile = Files.writeString(temp.resolve("final.mp4"), "video");
        Path sheet = Files.writeString(temp.resolve("contact.png"), "sheet");
        JsonNode report = HumanReviewTechnicalCheck.evaluate(JSON.readTree(PROBE), gates(true), finalFile, sheet,
            1080, 1920, 60.0, 60_000);

        assertTrue(report.path("passed").asBoolean());
        assertFalse(report.path("visualReviewRan").asBoolean());
        assertTrue(report.path("humanReviewRequired").asBoolean());
        assertEquals("HUMAN_REVIEW", report.path("reviewMode").asString());
        assertEquals(HumanReviewTechnicalCheck.REQUIRED_CHECKS.size(), report.path("checks").size());
        HumanReviewTechnicalCheck.requirePassed(report);
    }

    @Test
    void rejectsResolutionTimelineAudioAndGateFailures() throws Exception {
        Path finalFile = Files.writeString(temp.resolve("final.mp4"), "video");
        Path sheet = Files.writeString(temp.resolve("contact.png"), "sheet");
        JsonNode probe = JSON.readTree(PROBE);

        JsonNode wrongResolution = HumanReviewTechnicalCheck.evaluate(probe, gates(true), finalFile, sheet,
            720, 1280, 60.0, 60_000);
        assertFalse(wrongResolution.path("passed").asBoolean());
        assertTrue(wrongResolution.path("blocking").toString().contains("resolution"));

        JsonNode wrongTimeline = HumanReviewTechnicalCheck.evaluate(probe, gates(true), finalFile, sheet,
            1080, 1920, 60.0, 50_000);
        assertFalse(wrongTimeline.path("passed").asBoolean());
        assertTrue(wrongTimeline.path("blocking").toString().contains("timeline"));

        JsonNode wrongAudio = HumanReviewTechnicalCheck.evaluate(probe, gates(true), finalFile, sheet,
            1080, 1920, 40.0, 60_000);
        assertFalse(wrongAudio.path("passed").asBoolean());
        assertTrue(wrongAudio.path("blocking").toString().contains("duration")
            || wrongAudio.path("blocking").toString().contains("audio"));

        JsonNode failedGate = HumanReviewTechnicalCheck.evaluate(probe, gates(false), finalFile, sheet,
            1080, 1920, 60.0, 60_000);
        assertFalse(failedGate.path("passed").asBoolean());
        assertTrue(failedGate.path("blocking").toString().contains("video_signal")
            || failedGate.path("blocking").toString().contains("gates"));

        var error = assertThrows(HeronBusinessException.class,
            () -> HumanReviewTechnicalCheck.requirePassed(wrongResolution));
        assertEquals("human_review_technical_failed", error.getCode());
    }

    @Test
    void qualityReportStaysPendingAndNeverClaimsVisualPass() throws Exception {
        Path finalFile = Files.writeString(temp.resolve("final.mp4"), "video");
        Path sheet = Files.writeString(temp.resolve("contact.png"), "sheet");
        JsonNode report = HumanReviewTechnicalCheck.evaluate(JSON.readTree(PROBE), gates(true), finalFile, sheet,
            1080, 1920, 60.0, 60_000);
        JsonNode quality = JSON.readTree(HumanReviewTechnicalCheck.qualityReport(report, 6, "contact.png"));
        assertEquals("HUMAN_REVIEW", quality.path("reviewMode").asString());
        assertEquals("human_review_required", quality.path("screenshot").path("verdict").asString());
        assertTrue(quality.path("technicalReview").path("passed").asBoolean());
        assertFalse(quality.path("notes").isEmpty());
    }

    private static List<ProductionGate> gates(boolean passed) {
        return List.of(
            new ProductionGate("render", "raw.mp4", "ok", Map.of("bytes", 1), true),
            new ProductionGate("decode", "raw.mp4:streams", "ok", Map.of("audioStreams", 1), true),
            new ProductionGate("visual", "composition#index.html", "ok", Map.of("blankFrames", 0), true),
            new ProductionGate("video_signal", "final.mp4:vf", "ok",
                Map.of("blackSpans", 0, "longestBlackSeconds", 0, "freezeSpanCount", 0, "longestFreezeSeconds", 0),
                passed));
    }
}
