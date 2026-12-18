package org.dromara.heron.kernel.support;

import org.dromara.heron.domain.HeronBusinessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.Set;

/**
 * 自动发布前的审稿闸：只认落盘 PASS，缺失、不可解析、未通过一律拒绝。
 *
 * <p>放在 support 是为了让发布库存与生产实现反向解耦；这里不触碰任何生产状态。
 */
public final class PublishGateChecks {

    private static final Set<String> REVIEW_SEVERITIES = Set.of("BLOCKER", "MAJOR", "MINOR");
    private static final Set<String> REVIEW_SCHEMAS = Set.of("1.0");
    private static final Set<String> HUMAN_TECHNICAL_CHECKS = Set.of(
        "ffprobe_decode", "resolution", "audio_track", "duration", "video_signal", "timeline", "contact_sheet", "gates");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private PublishGateChecks() {
    }

    /** 自动发布只认落盘的审稿 PASS；任何缺失或未知契约都 fail closed。 */
    public static void checkEditorialPass(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new HeronBusinessException(409, "review_required", "该版本没有 AI 审稿记录，不能自动发布");
        }
        JsonNode record;
        try {
            record = JSON.readTree(raw);
        } catch (RuntimeException e) {
            throw new HeronBusinessException(409, "review_invalid", "AI 审稿记录无法解析，不能自动发布");
        }
        if (record == null || !record.isObject()) {
            throw new HeronBusinessException(409, "review_invalid", "AI 审稿记录结构不合法，不能自动发布");
        }
        String result = record.path("result").asString("");
        if (!"PASS".equals(result)) {
            throw new HeronBusinessException(409, "review_not_passed", "AI 审稿结论为 " + result + "，不能自动发布");
        }
        JsonNode issues = record.path("issues");
        if (!issues.isArray()) {
            throw new HeronBusinessException(409, "review_invalid", "AI 审稿记录的问题清单不合法");
        }
        for (JsonNode issue : issues) {
            String severity = issue.path("severity").asString("").strip();
            if (!REVIEW_SEVERITIES.contains(severity)) {
                throw new HeronBusinessException(409, "review_invalid",
                    "AI 审稿记录含未知严重级别：" + (severity.isBlank() ? "（空）" : severity));
            }
            if (!"MINOR".equals(severity)) {
                throw new HeronBusinessException(409, "review_not_passed",
                    "AI 审稿仍带 " + severity + "，不能自动发布");
            }
        }
        String schema = record.path("schemaVersion").asString("").strip();
        if (!REVIEW_SCHEMAS.contains(schema)) {
            throw new HeronBusinessException(409, "review_legacy",
                "AI 审稿记录早于当前契约（schemaVersion=" + (schema.isBlank() ? "缺失" : schema) + "），不能自动发布");
        }
        if ("evidence-review".equals(record.path("promptVersion").asString("").strip())) {
            String coreFacts = record.path("coreFacts").asString("").strip();
            if (!"supported".equals(coreFacts)) {
                throw new HeronBusinessException(409, "review_core_facts_unsupported",
                    "解说线审稿没有确认核心断言有据（coreFacts="
                        + (coreFacts.isBlank() ? "缺失" : coreFacts) + "），不能自动发布");
            }
        }
    }

    /** 自动发布前的视觉审稿校验：报告缺失、不可解析、无结论或未通过一律拒绝。 */
    public static void checkVisualPass(String qualityReport) {
        if (qualityReport == null || qualityReport.isBlank()) {
            throw new HeronBusinessException(409, "visual_review_missing", "该版本没有质量报告，不能入发布库存");
        }
        JsonNode report;
        try {
            report = JSON.readTree(qualityReport);
        } catch (RuntimeException e) {
            throw new HeronBusinessException(409, "visual_review_invalid", "质量报告无法解析，不能入发布库存");
        }
        if (!report.path("screenshot").has("verdict")) {
            throw new HeronBusinessException(409, "visual_review_missing", "视觉审稿未给出结论，不能自动发布");
        }
        if (!visualAccepted(report)) {
            throw new HeronBusinessException(409, "visual_review_required", "成片视觉审稿未通过，保留待人工确认");
        }
    }

    /** 视觉审稿通过：明确 pass、至少一帧、且没有遗留发现。 */
    public static boolean visualAccepted(JsonNode report) {
        JsonNode shot = report.path("screenshot");
        return "pass".equals(shot.path("verdict").asString("")) && shot.path("frames").asInt(0) > 0
            && shot.path("findings").isArray() && shot.path("findings").isEmpty();
    }

    /**
     * HUMAN_REVIEW 版本发布前复核确定性技术报告：不要求视觉 PASS，但技术检查必须全过且不冒充视觉 PASS。
     * 人工批准状态与双指纹由版本审核流程另外核对。
     */
    public static void checkHumanReviewTechnical(String qualityReport) {
        if (qualityReport == null || qualityReport.isBlank()) {
            throw new HeronBusinessException(409, "human_review_technical_missing", "该版本没有 HUMAN_REVIEW 技术报告");
        }
        JsonNode report;
        try {
            report = JSON.readTree(qualityReport);
        } catch (RuntimeException e) {
            throw new HeronBusinessException(409, "human_review_technical_invalid", "HUMAN_REVIEW 技术报告无法解析");
        }
        JsonNode technical = report.path("technicalReview");
        boolean checksValid = technical.path("checks").isArray()
            && technical.path("checks").size() >= HUMAN_TECHNICAL_CHECKS.size();
        if (!"HUMAN_REVIEW".equals(report.path("reviewMode").asString(""))
            || !"human_review_required".equals(report.path("screenshot").path("verdict").asString(""))
            || !technical.isObject() || !"HUMAN_REVIEW".equals(technical.path("reviewMode").asString(""))
            || !technical.path("passed").asBoolean(false)
            || technical.path("visualReviewRan").asBoolean(true)
            || !technical.path("blocking").isArray() || !technical.path("blocking").isEmpty()
            || !checksValid) {
            throw new HeronBusinessException(409, "human_review_technical_failed", "HUMAN_REVIEW 确定性技术检查未通过或报告不完整");
        }
        Set<String> seen = new java.util.HashSet<>();
        for (JsonNode check : technical.path("checks")) {
            String id = check.path("id").asString("");
            if (!check.path("passed").asBoolean(false) || !HUMAN_TECHNICAL_CHECKS.contains(id) || !seen.add(id)) {
                throw new HeronBusinessException(409, "human_review_technical_failed",
                    "HUMAN_REVIEW 技术检查项未通过或不合规：" + id);
            }
        }
        if (!seen.containsAll(HUMAN_TECHNICAL_CHECKS)) {
            throw new HeronBusinessException(409, "human_review_technical_failed", "HUMAN_REVIEW 缺少必需的技术检查项");
        }
    }
}
