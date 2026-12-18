package org.dromara.heron.video.pipeline;

import org.dromara.heron.api.contract.ProductionGate;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionRunVo;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * HUMAN_REVIEW 模式的确定性技术审片：只量可复核的成片事实，不调用任何视觉模型。
 *
 * <p>ffprobe 解码/流、分辨率、音轨、时长、视频信号、时间线对账、联络表与既有闸必须全部通过；
 * 输出写入 creative.json 的 technicalReview，成片裁决固定为 {@code HUMAN_REVIEW}，由人工确认。
 */
final class HumanReviewTechnicalCheck {

    static final String SCHEMA = "video-human-review/1";
    static final List<String> REQUIRED_CHECKS = List.of(
        "ffprobe_decode", "resolution", "audio_track", "duration", "video_signal", "timeline", "contact_sheet", "gates");

    private static final int TIMELINE_TOLERANCE_MS = 1500;
    private static final int AUDIO_TOLERANCE_MS = 2000;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private HumanReviewTechnicalCheck() {
    }

    /**
     * 现场 probe 成片并执行全部确定性检查。
     *
     * @return 技术检查报告；调用方须用 {@link #requirePassed(JsonNode)} 决定是否继续冻结
     */
    static ObjectNode check(ProductionRunVo run, Path work, Path finalFile, Path sheet, VideoRenderStage render,
                            List<ProductionGate> gates, int expectedWidth, int expectedHeight,
                            double audioSeconds, int expectedDurationMs) {
        JsonNode probe = render.decodeFile(run, work, VideoRenderStage.relative(work, finalFile));
        return evaluate(probe, gates, finalFile, sheet, expectedWidth, expectedHeight, audioSeconds, expectedDurationMs);
    }

    /** 纯计算版本：测试可直接给 probe、闸与时长，不必启动 ffmpeg。 */
    static ObjectNode evaluate(JsonNode probe, List<ProductionGate> gates, Path finalFile, Path sheet,
                               int expectedWidth, int expectedHeight, double audioSeconds, int expectedDurationMs) {
        int videoStreams = 0;
        int audioStreams = 0;
        int width = 0;
        int height = 0;
        double fps = 0;
        String videoCodec = "";
        String audioCodec = "";
        for (JsonNode stream : probe.path("streams")) {
            String kind = stream.path("codec_type").asString("");
            if ("video".equals(kind)) {
                videoStreams++;
                width = stream.path("width").asInt(0);
                height = stream.path("height").asInt(0);
                fps = VideoCompositionStage.rate(stream.path("r_frame_rate").asString(""));
                videoCodec = stream.path("codec_name").asString("");
            } else if ("audio".equals(kind)) {
                audioStreams++;
                audioCodec = stream.path("codec_name").asString("");
            }
        }
        double durationSeconds = number(probe.path("format").path("duration"), 0);
        long durationMs = Math.round(durationSeconds * 1000);
        long audioMs = Math.round(audioSeconds * 1000);

        List<ObjectNode> checks = new ArrayList<>();
        ObjectNode ffprobe = measuredCheck("ffprobe_decode",
            videoStreams == 1 && audioStreams == 1 && !videoCodec.isBlank() && !audioCodec.isBlank() && durationSeconds > 0,
            videoStreams == 1 && audioStreams == 1 && durationSeconds > 0 ? "ffprobe 返回 1 视频 1 音频流且可读时长"
                : "ffprobe 流数或时长不符合成片要求",
            map("videoStreams", videoStreams, "audioStreams", audioStreams,
                "videoCodec", videoCodec, "audioCodec", audioCodec, "durationMs", durationMs, "fps", fps));
        checks.add(ffprobe);

        checks.add(measuredCheck("resolution",
            videoStreams == 1 && width == expectedWidth && height == expectedHeight,
            width == expectedWidth && height == expectedHeight ? "分辨率与冻结 Profile 一致"
                : "分辨率不是 " + expectedWidth + "x" + expectedHeight,
            map("width", width, "height", height, "expectedWidth", expectedWidth, "expectedHeight", expectedHeight)));

        checks.add(measuredCheck("audio_track",
            audioStreams == 1 && !audioCodec.isBlank(),
            audioStreams == 1 && !audioCodec.isBlank() ? "恰有 1 条可读音频流" : "缺少音频流或音频编码不可读",
            map("audioStreams", audioStreams, "audioCodec", audioCodec, "audioMs", audioMs)));

        long audioDeltaMs = Math.abs(durationMs - audioMs);
        checks.add(measuredCheck("duration",
            durationMs > 0 && audioDeltaMs <= AUDIO_TOLERANCE_MS,
            audioDeltaMs <= AUDIO_TOLERANCE_MS ? "成片时长与实测音频相差不超过 2 秒"
                : "成片时长与实测音频相差 " + audioDeltaMs + "ms",
            map("durationMs", durationMs, "audioMs", audioMs, "deltaMs", audioDeltaMs,
                "toleranceMs", AUDIO_TOLERANCE_MS)));

        ProductionGate signal = gates == null ? null : gates.stream()
            .filter(gate -> "video_signal".equals(gate.gate())).reduce((first, second) -> second).orElse(null);
        boolean signalPassed = signal != null && signal.passed();
        long blackSpans = signal == null ? -1 : longValue(signal.measured().get("blackSpans"), -1);
        boolean noBlockingBlack = signal == null || blackSpans <= 0;
        checks.add(measuredCheck("video_signal",
            signalPassed && noBlockingBlack,
            signalPassed && noBlockingBlack ? "视频信号闸通过，无整段纯黑"
                : "视频信号闸缺失或未通过",
            map("gatePresent", signal != null, "gatePassed", signalPassed,
                "blackSpans", signal == null ? -1 : blackSpans,
                "longestBlackSeconds", signal == null ? 0 : signal.measured().getOrDefault("longestBlackSeconds", 0),
                "freezeSpanCount", signal == null ? -1 : signal.measured().getOrDefault("freezeSpanCount", 0),
                "longestFreezeSeconds", signal == null ? 0 : signal.measured().getOrDefault("longestFreezeSeconds", 0))));

        long timelineDeltaMs = Math.abs(durationMs - expectedDurationMs);
        checks.add(measuredCheck("timeline",
            expectedDurationMs > 0 && timelineDeltaMs <= TIMELINE_TOLERANCE_MS,
            timelineDeltaMs <= TIMELINE_TOLERANCE_MS ? "成片时长与冻结分镜时间线对账通过"
                : "成片时长与分镜末镜 endMs 相差 " + timelineDeltaMs + "ms",
            map("durationMs", durationMs, "expectedDurationMs", expectedDurationMs,
                "deltaMs", timelineDeltaMs, "toleranceMs", TIMELINE_TOLERANCE_MS)));

        long sheetBytes = fileSize(sheet);
        checks.add(measuredCheck("contact_sheet",
            sheetBytes > 0 && finalFile != null && fileSize(finalFile) > 0,
            sheetBytes > 0 ? "成片与联络表均已落盘" : "联络表缺失或为空",
            map("sheetBytes", sheetBytes, "sheetSha256", sheetBytes > 0 ? ProductionGates.sha256(sheet) : "",
                "finalBytes", finalFile == null ? 0 : fileSize(finalFile))));

        List<String> failedGates = gates == null ? List.of("gates_missing")
            : gates.stream().filter(gate -> !gate.passed()).map(ProductionGate::gate).toList();
        checks.add(measuredCheck("gates",
            failedGates.isEmpty() && gates != null,
            failedGates.isEmpty() ? "前置渲染、音频、视觉与技术闸全部通过" : "存在未通过的前置闸",
            map("gateCount", gates == null ? 0 : gates.size(), "failedGates", failedGates.size())));

        ArrayNode blocking = JSON.createArrayNode();
        for (ObjectNode check : checks) {
            if (!check.path("passed").asBoolean(false)) {
                blocking.add(check.path("id").asString("") + "：" + check.path("reason").asString(""));
            }
        }
        ObjectNode report = JSON.createObjectNode();
        report.put("schemaVersion", SCHEMA);
        report.put("reviewMode", ReviewMode.HUMAN_REVIEW.name());
        report.put("passed", blocking.isEmpty());
        report.put("visualReviewRan", false);
        report.put("humanReviewRequired", true);
        report.set("checks", JSON.valueToTree(checks));
        report.set("blocking", blocking);
        return report;
    }

    /** 技术检查失败即拒绝继续冻结，不生成人工审片版本。 */
    static void requirePassed(JsonNode report) {
        if (report != null && report.path("passed").asBoolean(false)) {
            return;
        }
        String reasons = report == null ? "技术检查报告缺失"
            : report.path("blocking").isArray() && !report.path("blocking").isEmpty()
                ? report.path("blocking").toString() : "技术检查未通过";
        throw new HeronBusinessException(409, "human_review_technical_failed",
            "HUMAN_REVIEW 确定性技术检查未通过：" + reasons);
    }

    /** 版本 quality_report 使用的人工审片报告：明确未跑视觉模型，最终结论由审片人决定。 */
    static String qualityReport(JsonNode technicalReview, int frames, String sheetName) {
        ObjectNode report = JSON.createObjectNode();
        report.put("schemaVersion", "human-review/1");
        report.put("mode", "final");
        report.put("reviewMode", ReviewMode.HUMAN_REVIEW.name());
        report.put("promptVersion", "human-review-deterministic");
        report.put("model", "none");
        ObjectNode screenshot = report.putObject("screenshot");
        screenshot.put("verdict", "human_review_required");
        screenshot.put("frames", frames);
        screenshot.put("contactSheet", sheetName == null ? "" : sheetName);
        screenshot.put("reason", "HUMAN_REVIEW 模式未调用视觉模型，仅完成确定性技术检查，等待人工审片");
        screenshot.putArray("findings");
        report.set("technicalReview", technicalReview == null ? JSON.createObjectNode() : technicalReview);
        report.putArray("notes").add("visual_review_not_run").add("human_review_required");
        ObjectNode summary = report.putObject("summary");
        summary.put("technicalPassed", technicalReview != null && technicalReview.path("passed").asBoolean(false));
        summary.put("blocking", technicalReview == null ? 0 : technicalReview.path("blocking").size());
        return report.toString();
    }

    private static long fileSize(Path file) {
        try {
            return file != null && Files.isRegularFile(file) ? Files.size(file) : -1;
        } catch (IOException e) {
            return -1;
        }
    }

    private static ObjectNode measuredCheck(String id, boolean passed, String reason, Map<String, Object> measured) {
        ObjectNode check = JSON.createObjectNode();
        check.put("id", id);
        check.put("passed", passed);
        check.put("reason", reason);
        check.set("measured", JSON.valueToTree(measured));
        return check;
    }

    private static Map<String, Object> map(Object... pairs) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            values.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return values;
    }

    private static double number(JsonNode node, double fallback) {
        if (node == null) {
            return fallback;
        }
        if (node.isNumber()) {
            return node.asDouble();
        }
        if (node.isString()) {
            try {
                return Double.parseDouble(node.asString(""));
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private static long longValue(Object value, long fallback) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text) {
            try {
                return Long.parseLong(text.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }
}
