package org.dromara.heron.video.pipeline;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.dromara.common.json.utils.JsonUtils;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.HeronAccessException;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronVideoVersion;
import org.dromara.heron.domain.creative.NarrationMode;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.VideoFileVo;
import org.dromara.heron.domain.vo.ProductionArtifactVo;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import org.dromara.heron.video.media.CoverBrief;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** 按版本冻结来源验收交付闸、创意报告和产物清单，校验预览与保留操作的文件归属。 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class VideoProductionChecks {

    private static final Set<String> KINDS = Set.of("mp4", "contact_sheet", "script", "subtitles", "checks", "asset_manifest");
    private static final Set<String> GATES = Set.of("schema", "evidence", "audio", "audio_mix", "subtitles", "render",
        "decode", "visual", "aigc_metadata", "aigc_visible", "assets");
    private static final Set<String> DATA_KINDS = Set.of("mp4", "contact_sheet", "script", "subtitles", "checks",
        "asset_manifest", "dataset");
    private static final Set<String> DATA_GATES = Set.of("schema", "evidence", "data", "audio", "audio_mix", "subtitles",
        "render", "decode", "visual", "aigc_metadata", "aigc_visible", "assets");
    /** 有策划结论时多一道故事闸：策划依据要在生产快照上复核一遍，才算数。 */
    private static final Set<String> STORY_GATES = Set.of("schema", "evidence", "data", "story", "audio", "audio_mix",
        "subtitles", "render", "decode", "visual", "aigc_metadata", "aigc_visible", "assets");
    /** 趋势线多一份 trend.json 产物与一道趋势判定闸；其余与数据看板线一致。 */
    private static final Set<String> TREND_KINDS = Set.of("mp4", "contact_sheet", "script", "subtitles", "checks",
        "asset_manifest", "dataset", "trend");
    private static final Set<String> TREND_GATES = Set.of("schema", "evidence", "data", "trend", "audio", "audio_mix",
        "subtitles", "render", "decode", "visual", "aigc_metadata", "aigc_visible", "assets");
    /** 知识解释线多一份 citations.json 产物与一道引用闸；不取数，故没有 data 闸。 */
    private static final Set<String> KNOWLEDGE_KINDS = Set.of("mp4", "contact_sheet", "script", "subtitles", "checks",
        "asset_manifest", "citations");
    private static final Set<String> KNOWLEDGE_GATES = Set.of("schema", "evidence", "citation", "audio", "audio_mix",
        "subtitles", "render", "decode", "visual", "aigc_metadata", "aigc_visible", "assets");

    private final ProductionArtifactService artifacts;
    private final HeronProductionProperties properties;

    /** 版本冻结输入里的 kind 决定产物清单、闸清单与脚本契约；不读实时配置，重放口径一致。 */
    static boolean dataBoard(HeronVideoVersion version) {
        return dataBoard(JsonUtils.getJsonMapper().readTree(version.getInputSnapshot()));
    }

    /** 趋势洞察线：和数据看板共用取数，但多一道趋势判定闸与一份 trend.json 产物。 */
    static boolean trend(HeronVideoVersion version) {
        return trend(JsonUtils.getJsonMapper().readTree(version.getInputSnapshot()));
    }

    /** 知识解释线：素材来自固定版本的知识包，产物多一份 citations.json、闸多一道引用校验。 */
    static boolean knowledgeExplainer(HeronVideoVersion version) {
        return knowledgeExplainer(JsonUtils.getJsonMapper().readTree(version.getInputSnapshot()));
    }

    static boolean creativeVersion(HeronVideoVersion version) {
        return version.getInputSnapshot() != null && CreativeDirector.MODE.equals(JsonUtils.getJsonMapper()
            .readTree(version.getInputSnapshot()).path("creativeMode").asString(""));
    }

    /** 版本冻结输入是否要求人工审片；旧快照缺省 AI_VISION。 */
    static boolean humanReview(HeronVideoVersion version) {
        if (version == null || version.getInputSnapshot() == null || version.getInputSnapshot().isBlank()) {
            return false;
        }
        try {
            return ReviewMode.HUMAN_REVIEW == ReviewMode.parse(JsonUtils.getJsonMapper()
                .readTree(version.getInputSnapshot()).path("reviewMode").asString(""));
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 创作模式附加独立 QA 闸，不去掉原线的事实与授权闸。 */
    static Set<String> requiredGates(HeronVideoVersion version) {
        Set<String> required = laneGates(version);
        if (creativeVersion(version)) {
            required = new HashSet<>(required);
            required.addAll(Set.of("creative_qa", "creative_beat", "subtitles_burn"));
        }
        return required;
    }

    private static Set<String> laneGates(HeronVideoVersion version) {
        if (trend(version)) {
            return TREND_GATES;
        }
        if (knowledgeExplainer(version)) {
            return KNOWLEDGE_GATES;
        }
        if (!dataBoard(version)) {
            return GATES;
        }
        // 故事闸只在有策划结论时要求：没有故事的老快照重跑不能因为少一道闸就失败。
        return story(version) ? STORY_GATES : DATA_GATES;
    }

    /** 冻结输入里有没有策划结论。 */
    private static boolean story(JsonNode input) {
        JsonNode node = input.path("selection").path("story");
        return node.isObject() && !node.isEmpty();
    }

    /** 某版本有没有策划结论。 */
    private static boolean story(HeronVideoVersion version) {
        return story(JsonUtils.getJsonMapper().readTree(version.getInputSnapshot()));
    }

    private static boolean dataBoard(JsonNode input) {
        return "data_board".equals(input.path("kind").asString(""));
    }

    private static boolean trend(JsonNode input) {
        return "trend".equals(input.path("kind").asString(""));
    }

    private static boolean knowledgeExplainer(JsonNode input) {
        return "knowledge_explainer".equals(input.path("kind").asString(""));
    }

    /** 查询、审核、下载均核对版本与任务的不可变归属。 */
    static void requireTask(HeronVideoVersion version, HeronProductionTask task) {
        if (version == null || task == null || ProductionBizType.music_video.name().equals(task.getBizType())
            || !Objects.equals(version.getTaskId(), task.getId()) || !Objects.equals(version.getId(), task.getVersionId())
            || !Objects.equals(version.getWorkId(), task.getBizId()) || !Objects.equals(version.getOwnerId(), task.getOwnerId())) {
            throw new HeronAccessException();
        }
    }

    /** 只接受完整、同版本同尝试的清单；过期查询可只校验描述而不读取文件。 */
    void validateManifest(HeronVideoVersion version, HeronProductionTask task, List<ProductionArtifactVo> files, boolean verifyFiles) {
        requireTask(version, task);
        boolean dataBoard = dataBoard(version);
        boolean trend = trend(version);
        boolean knowledge = knowledgeExplainer(version);
        Set<String> expected = trend ? TREND_KINDS : knowledge ? KNOWLEDGE_KINDS : dataBoard ? DATA_KINDS : KINDS;
        if (creativeVersion(version)) {
            expected = new HashSet<>(expected);
            expected.addAll(Set.of("creative", "opening_preview"));
        }
        boolean hasCover = files != null && files.stream().anyMatch(file -> file != null && "cover".equals(file.kind()));
        boolean hasCoverThumb = files != null && files.stream().anyMatch(file -> file != null && "cover_thumb".equals(file.kind()));
        if (files == null || (files.size() != expected.size() && files.size() != expected.size() + 2)
            || hasCover != hasCoverThumb) {
            throw conflict("manifest_invalid", trend ? "必须具备全部八类产物（含 dataset 与 trend），封面只能成对增加"
                : knowledge ? "必须具备全部七类产物（含 citations），封面只能成对增加"
                : dataBoard ? "必须具备全部七类产物（含 dataset），封面只能成对增加"
                : "必须具备全部六类产物，封面只能成对增加两张");
        }
        Set<String> allowed = new HashSet<>(expected);
        allowed.addAll(Set.of("cover", "cover_thumb"));
        Set<String> kinds = new HashSet<>();
        Set<String> ids = new HashSet<>();
        String prefix = "videos/" + version.getWorkId() + "/v" + version.getId() + "/a" + task.getAttemptNo() + "-" + task.getRunToken() + "/";
        for (ProductionArtifactVo file : files) {
            if (file == null || !allowed.contains(file.kind()) || !kinds.add(file.kind()) || file.artifactId() == null
                || !file.artifactId().matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}") || !ids.add(file.artifactId())
                || file.sha256() == null || !file.sha256().matches("[0-9a-f]{64}") || file.bytes() <= 0
                || file.bytes() > properties.getNewsMaxBytes()) throw conflict("manifest_invalid", "产物描述不完整或重复");
            boolean captionJson = "subtitles".equals(file.kind()) && "application/json".equals(file.mediaType());
            String extension = switch (file.kind()) { case "mp4", "opening_preview" -> "mp4"; case "contact_sheet", "cover", "cover_thumb" -> "png"; case "subtitles" -> captionJson ? "json" : "srt"; default -> "json"; };
            String mediaType = switch (file.kind()) { case "mp4", "opening_preview" -> "video/mp4"; case "contact_sheet", "cover", "cover_thumb" -> "image/png"; case "subtitles" -> captionJson ? "application/json" : "application/x-subrip"; default -> "application/json"; };
            if (!Objects.equals(file.storageKey(), prefix + file.artifactId() + "." + extension)
                || !Objects.equals(file.mediaType(), mediaType)) throw conflict("artifact_association", "产物不属于本版本或媒体类型错误");
            if (verifyFiles) {
                safePath(file);
                artifacts.verify(file);
            }
        }
        if (!kinds.containsAll(expected)) {
            throw conflict("manifest_invalid", "基础产物缺失，封面不能顶替成片、联络表、脚本、字幕、检查或资产清单");
        }
    }

    /** 只信任当前交付清单中与本成片字节绑定的创意审片件。 */
    JsonNode creativeDelivery(List<ProductionArtifactVo> files) {
        var creative = files.stream().filter(file -> "creative".equals(file.kind())).findFirst()
            .orElseThrow(() -> conflict("creative_delivery_missing", "创意交付记录缺失"));
        var video = files.stream().filter(file -> "mp4".equals(file.kind())).findFirst().orElseThrow();
        safePath(creative);
        try (var stream = artifacts.openVerified(creative)) {
            byte[] bytes = stream.readNBytes(4 * 1024 * 1024 + 1);
            if (bytes.length > 4 * 1024 * 1024 || bytes.length != creative.bytes()
                || !DigestUtil.sha256Hex(bytes).equals(creative.sha256())) {
                throw conflict("creative_delivery_invalid", "创意交付记录指纹不匹配或超过大小限制");
            }
            JsonNode report = JsonUtils.getJsonMapper().readTree(bytes);
            var qa = report.path("finalReview");
            var plan = report.path("plan");
            var body = qa.path("body");
            String reviewMode = report.path("reviewMode").asString("AI_VISION");
            boolean baseValid = report.path("schemaVersion").asInt(0) == 1
                && "CREATION_COMPLETE".equals(report.path("status").asText())
                && report.path("mediaPublishEligible").isBoolean() && report.path("scenes").isArray()
                && report.path("reviews").isArray()
                && plan.path("direction").path("creative").path("body").isObject()
                && plan.path("visual").path("body").isObject() && plan.path("music").path("body").isObject()
                && plan.path("storyboard").path("body").path("shots").isArray()
                && DigestUtil.sha256Hex(video.sha256()).equals(qa.path("inputHash").asText());
            if (!baseValid) {
                throw conflict("creative_delivery_invalid", "成片创意交付记录不完整或指纹不匹配");
            }
            if ("HUMAN_REVIEW".equals(reviewMode)) {
                if (!"HUMAN_REVIEW".equals(body.path("verdict").asText())
                    || !body.path("findings").isArray() || !body.path("findings").isEmpty()) {
                    throw conflict("creative_delivery_invalid", "HUMAN_REVIEW 成片必须以待人工审片裁决冻结");
                }
                validateTechnicalReview(report.path("technicalReview"));
            } else if ("AI_VISION".equals(reviewMode)) {
                if (!"PASS".equals(body.path("verdict").asText()) || !body.path("findings").isArray()
                    || !body.path("findings").isEmpty()
                    || !body.path("score").isNumber() || body.path("score").asDouble() < 80
                    || body.path("score").asDouble() > 100) {
                    throw conflict("creative_delivery_invalid", "成片未通过对应的创意质量闸");
                }
            } else {
                throw conflict("creative_delivery_invalid", "未知审片模式：" + reviewMode);
            }
            if (report.path("mediaPublishEligible").asBoolean()) {
                JsonNode music = plan.path("music").path("body");
                String license = music.path("license").asString("");
                if (!"preview+publish".equals(music.path("useScope").asString("")) || license.isBlank()
                    || "unverified".equalsIgnoreCase(license) || music.path("source").asString("").isBlank()) {
                    throw conflict("creative_media_not_cleared", "发布标记与冻结音乐授权记录不一致");
                }
            }
            return report;
        } catch (IOException | tools.jackson.core.JacksonException e) {
            throw conflict("creative_delivery_invalid", "创意交付记录不可读");
        }
    }

    /** 人工审片技术报告必须完整覆盖全部确定性检查且无阻断项；不得伪装成视觉 PASS。 */
    static void validateTechnicalReview(JsonNode technical) {
        if (!technical.isObject()
            || !HumanReviewTechnicalCheck.SCHEMA.equals(technical.path("schemaVersion").asString(""))
            || !"HUMAN_REVIEW".equals(technical.path("reviewMode").asString(""))
            || !technical.path("passed").isBoolean() || !technical.path("passed").asBoolean()
            || !technical.path("visualReviewRan").isBoolean() || technical.path("visualReviewRan").asBoolean()
            || !technical.path("humanReviewRequired").asBoolean(false)
            || !technical.path("blocking").isArray() || !technical.path("blocking").isEmpty()
            || !technical.path("checks").isArray()) {
            throw conflict("creative_delivery_invalid", "HUMAN_REVIEW 确定性技术报告缺失、未通过或包含阻断项");
        }
        Set<String> seen = new HashSet<>();
        for (JsonNode check : technical.path("checks")) {
            String id = check.path("id").asString("");
            if (!check.isObject() || !check.path("passed").asBoolean(false)
                || !HumanReviewTechnicalCheck.REQUIRED_CHECKS.contains(id) || !seen.add(id)) {
                throw conflict("creative_delivery_invalid", "HUMAN_REVIEW 技术检查项不完整、重复或未通过：" + id);
            }
        }
        if (!seen.containsAll(HumanReviewTechnicalCheck.REQUIRED_CHECKS)) {
            throw conflict("creative_delivery_invalid", "HUMAN_REVIEW 缺少必需的技术检查项");
        }
    }

    /** DB 审片内容与已校验报告文件必须一致，不能对另一个脚本/闸报告作决议。 */
    void verifyReports(List<ProductionArtifactVo> files, String script, String checks) {
        for (String kind : List.of("script", "checks")) {
            ProductionArtifactVo file = files.stream().filter(a -> kind.equals(a.kind())).findFirst().orElseThrow();
            if (file.bytes() > 256 * 1024) throw conflict("report_oversized", "脚本或检查报告超过上限");
            safePath(file);
            // 字节来源交给产物服务：对象存储模式下本地定稿文件已上传即删。
            try (var input = artifacts.openVerified(file)) {
                byte[] bytes = input.readNBytes(256 * 1024 + 1);
                if (bytes.length != file.bytes() || !DigestUtil.sha256Hex(bytes).equals(file.sha256())
                    || !JsonUtils.getJsonMapper().readTree(bytes).equals(JsonUtils.getJsonMapper().readTree("script".equals(kind) ? script : checks))) {
                    throw conflict("report_mismatch", "脚本或检查文件与版本报告不一致");
                }
            } catch (IOException | tools.jackson.core.JacksonException e) {
                throw conflict("report_unreadable", "脚本或检查报告不可读");
            }
        }
    }

    /** 闸口必须全部存在且通过，检查明细按各闸的实测字段验收。 */
    static void validateChecks(String checks, boolean dataBoard) {
        validateChecks(checks, dataBoard ? DATA_GATES : GATES);
    }

    /** 按版本自己的产线取闸集：趋势线有 trend 闸，文章线没有 data 闸。 */
    static void validateChecks(String checks, HeronVideoVersion version) {
        validateChecks(checks, requiredGates(version));
    }

    /**
     * 校验完整闸报告：必需闸必须全部出现且通过，明细字段与实测值只接受安全形状。
     *
     * <p>sfx 的显式 SKIP 是唯一放行的未通过项，必须带状态、错误码与 skipped/missingAsset 指标，
     * 且不能声称 rendered。音轨、封面与冻结段的诊断信息仅在对应闸内按字段接受。
     *
     * @param checks        闸报告 JSON 数组
     * @param requiredGates 本产线要求的闸名集合
     * @throws HeronBusinessException 409 {@code news_checks_invalid}/{@code news_gate_failed}/{@code news_checks_incomplete}
     */
    static void validateChecks(String checks, Set<String> requiredGates) {
        boundedJson(checks);
        JsonNode list = JsonUtils.getJsonMapper().readTree(checks);
        if (!list.isArray() || list.isEmpty() || list.size() > 200) throw conflict("checks_invalid", "完整检查报告缺失");
        Set<String> seen = new HashSet<>();
        for (JsonNode check : list) {
            String gate = check.path("gate").asText();
            boolean handledSfxSkip = "sfx".equals(gate) && "SKIP".equals(check.path("status").asText())
                && check.path("passed").asBoolean(false) && check.path("code").asText().matches("[A-Z][A-Z0-9_]{0,63}")
                && check.path("measured").path("skipped").asBoolean(false)
                && !check.path("measured").path("rendered").asBoolean(true)
                && check.path("measured").path("missingAsset").asBoolean(false);
            Set<String> allowedFields = new HashSet<>(Set.of("gate", "inputLocator", "passed", "reason", "measured"));
            if ("sfx".equals(gate) && "SKIP".equals(check.path("status").asText())) {
                allowedFields.addAll(Set.of("status", "code"));
            }
            if (!check.isObject() || !allowedFields.containsAll(JsonUtils.parseMap(JsonUtils.toJsonString(check)).keySet())
                || !gate.matches("[a-z][a-z0-9_]{0,63}") || !check.path("passed").isBoolean()
                || !(check.path("passed").asBoolean(false) || handledSfxSkip)
                || !check.path("inputLocator").asText().matches("[a-zA-Z0-9_.:#\\[\\]-]{1,256}")
                || check.path("reason").getNodeType() != tools.jackson.databind.node.JsonNodeType.STRING || check.path("reason").asText().length() > 2000
                || check.path("reason").asText().contains("/") || check.path("reason").asText().contains("\\")
                || !check.path("measured").isObject()) throw conflict("gate_failed", "检查闸缺失、失败或报告不安全");
            for (var entry : check.path("measured").properties()) {
                String key = entry.getKey();
                if (!key.matches("[a-zA-Z][a-zA-Z0-9_]{0,63}")) throw conflict("checks_invalid", "实测指标名称不合法");
                if (!validMeasurement(gate, key, entry.getValue())) {
                    throw conflict("checks_invalid", "实测值与检查闸契约不符：" + gate + "." + key);
                }
            }
            seen.add(gate);
        }
        if (!seen.containsAll(requiredGates)) {
            throw conflict("checks_incomplete", "结构、依据、数据、音轨、字幕、渲染、解码、视觉、AIGC或许可闸缺失");
        }
    }

    private static boolean validMeasurement(String gate, String key, JsonNode value) {
        String text = value.isString() ? value.asString("") : null;
        return switch (gate + "." + key) {
            case "narration_mode.requested" -> NarrationMode.valid(text);
            case "narration_mode.resolved" -> NarrationMode.VOICEOVER.equals(text) || NarrationMode.MUSIC.equals(text);
            case "narration_mode.reason" -> diagnosticText(text, 2000);
            case "cover.selected" -> text != null && text.matches("v[1-3]");
            case "cover.headline" -> diagnosticText(text, CoverBrief.MAX_HEADLINE);
            // 历史成片只存冻结计数，新版保留实测时间窗与关联镜头，供审片定位。
            case "video_signal.freezeSpans" -> value.isIntegralNumber() && value.asLong() >= 0 || validFreezeSpans(value);
            // 运动曲线只收非负有限数：每秒平均帧间差不可能为负，畸形形状直接拒收。
            case "video_signal.motionCurve" -> validMotionCurve(value);
            case "video_signal.motionPeaks" -> validMotionPeaks(value);
            case "video_signal.motionFlatSeconds" -> value.isIntegralNumber() && value.asLong() >= 0;
            default -> value.isNumber() || value.isBoolean()
                || "assetId".equals(key) && text != null && text.matches("[1-9][0-9]{0,18}");
        };
    }

    /** 每秒运动曲线：1~600 个 0–255 的有限数；空曲线与负值都不是合法实测。 */
    private static boolean validMotionCurve(JsonNode curve) {
        if (!curve.isArray() || curve.isEmpty() || curve.size() > 600) return false;
        for (JsonNode value : curve) {
            if (!value.isNumber()) return false;
            double diff = value.asDouble();
            if (!Double.isFinite(diff) || diff < 0 || diff > 255) return false;
        }
        return true;
    }

    /** 峰值秒：最多 3 个 {sec, diff}，只允许这两个键，sec 非负整数、diff 为 0–255 的有限数。 */
    private static boolean validMotionPeaks(JsonNode peaks) {
        if (!peaks.isArray() || peaks.size() > 3) return false;
        for (JsonNode peak : peaks) {
            if (!peak.isObject() || peak.size() != 2 || !peak.path("sec").isIntegralNumber()
                || peak.path("sec").asLong() < 0 || !peak.path("diff").isNumber()) {
                return false;
            }
            double diff = peak.path("diff").asDouble();
            if (!Double.isFinite(diff) || diff < 0 || diff > 255) return false;
        }
        return true;
    }

    private static boolean diagnosticText(String text, int maxLength) {
        return text != null && text.codePointCount(0, text.length()) <= maxLength
            && !text.contains("/") && !text.contains("\\") && text.chars().noneMatch(Character::isISOControl);
    }

    private static boolean validFreezeSpans(JsonNode spans) {
        if (!spans.isArray()) return false;
        for (JsonNode span : spans) {
            JsonNode start = span.path("startSec");
            JsonNode end = span.path("endSec");
            JsonNode shots = span.path("shotIds");
            if (!span.isObject() || span.size() != 3 || !start.isNumber() || !end.isNumber()
                || start.asDouble() < 0 || !Double.isFinite(end.asDouble()) || end.asDouble() <= start.asDouble()
                || !shots.isArray() || shots.size() > 30) {
                return false;
            }
            for (JsonNode id : shots) {
                if (!id.isString() || !id.asString("").matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,79}")) return false;
            }
        }
        return true;
    }

    /** 新闻文件使用固定服务端布局，逐层拒绝符号链接；复用底座哈希校验。 */
    Path safePath(ProductionArtifactVo file) {
        String key = file.storageKey();
        if (key == null || !key.matches("videos/[0-9]+/v[0-9]+/a[1-9][0-9]*-[0-9a-f-]{36}/[0-9a-f-]{36}\\.(mp4|png|json|srt)")) {
            throw conflict("file_path_invalid", "产物位置不合法");
        }
        Path root = properties.getDataRoot().toAbsolutePath().normalize();
        Path path = root.resolve(key).normalize();
        if (!path.startsWith(root)) throw conflict("file_path_invalid", "产物位置不合法");
        Path current = path.getRoot();
        for (Path part : path) {
            current = current.resolve(part);
            if (Files.isSymbolicLink(current)) throw conflict("file_symlink", "产物不允许符号链接");
        }
        try {
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !path.toRealPath().startsWith(root.toRealPath())) {
                throw conflict("file_path_invalid", "产物位置不合法");
            }
        } catch (IOException e) { throw conflict("file_unreadable", "产物不可读"); }
        return path;
    }

    /** 在版本锁内校验并打开：这里只钉死新闻产物的键形状，字节来源交给产物服务（本地盘或对象存储）。 */
    VideoFileVo openFile(HeronVideoVersion version, ProductionArtifactVo file) {
        safePath(file);
        String name = "news-" + version.getWorkId() + "-v" + version.getVersionNo()
            + requirePreviewKind(file.kind());
        return new VideoFileVo(name, file.mediaType(), file.bytes(), file.sha256(), artifacts.openVerified(file));
    }

    /** 预览只开放画面与实际字幕；内部脚本、检查和快照不扩大读取范围。 */
    static String requirePreviewKind(String kind) {
        return switch (Objects.toString(kind, "")) {
            case "mp4" -> ".mp4";
            case "opening_preview" -> "-opening.mp4";
            case "contact_sheet" -> "-contact.png";
            case "cover" -> "-cover.png";
            case "cover_thumb" -> "-cover-thumb.png";
            case "subtitles" -> "-subtitles.json";
            default -> throw new HeronAccessException();
        };
    }

    /** 任一人工保留标记或失败证据都阻止新闻保留期清理。 */
    boolean hasKeep(HeronProductionTask task, List<ProductionArtifactVo> files) {
        for (ProductionArtifactVo file : files) {
            Path path = safePath(file).getParent();
            while (path != null) {
                if (Files.exists(path.resolve(".keep"), LinkOption.NOFOLLOW_LINKS)) return true;
                path = path.getParent();
            }
        }
        Path work = properties.getDataRoot().toAbsolutePath().normalize().resolve("work");
        // 尝试目录按 biz_type 名分道；任务属于哪条线就查哪条线的目录。
        Path taskRoot = work.resolve(task.getBizType()).resolve(Long.toString(task.getId()));
        if (!Files.exists(taskRoot, LinkOption.NOFOLLOW_LINKS)) return false;
        for (Path parent = taskRoot; parent != null && parent.startsWith(work); parent = parent.getParent()) {
            if (Files.isSymbolicLink(parent) || Files.exists(parent.resolve(".keep"), LinkOption.NOFOLLOW_LINKS)) return true;
        }
        try (var paths = Files.walk(taskRoot, 3)) {
            return paths.anyMatch(path -> Files.isSymbolicLink(path) || ".keep".equals(path.getFileName().toString()));
        } catch (IOException e) { throw conflict("keep_unreadable", "无法确认人工保留标记"); }
    }

    static void boundedJson(String json) {
        if (json == null || json.getBytes(StandardCharsets.UTF_8).length > 256 * 1024 || !JsonUtils.isJson(json)) {
            throw conflict("json_invalid", "业务 JSON 缺失、非法或超过 256KiB");
        }
    }

    static HeronBusinessException conflict(String code, String message) { return new HeronBusinessException(409, "news_" + code, message); }
}
