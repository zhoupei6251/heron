package org.dromara.heron.video.pipeline;

import org.dromara.heron.video.director.BeatAnalysis;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.video.evidence.dataset.DatasetVisualFocus;
import org.dromara.heron.kernel.support.ModelJson;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 导演提示与返工辅助：镜头任务卡拼装、审稿笔记解析、画面焦点映射。 */
@Slf4j
public final class VideoDirectorStage {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private VideoDirectorStage() {
    }

    static String shotGoal(DirectorPipeline.Shot shot, JsonNode script,
                                   TreatmentDirector.Treatment treatment, BeatAnalysis.Beats beats) {
        return "镜头 " + shot.id() + "：画面目的「" + shot.title() + "」，时长 "
            + String.format(Locale.ROOT, "%.2f", (shot.endMs() - shot.startMs()) / 1000.0) + " 秒。"
            + (shot.image().isEmpty() ? "" : "可用配图 " + shot.image() + "（相对路径引用）。")
            + visualWorldGoal(treatment)
            + storyTemplateGoal(treatment)
            + vibeGoal(treatment, beats, shot);
    }

    static List<String> parseShotFindings(String review) {
        try {
            JsonNode node = JSON.readTree(ModelJson.unwrap(review));
            List<String> notes = new ArrayList<>();
            for (JsonNode finding : node.path("findings")) {
                String issue = finding.path("issue").asString("");
                String fix = finding.path("fix").asString("");
                if (!issue.isBlank()) {
                    notes.add(issue + (fix.isBlank() ? "" : "；建议：" + fix));
                }
            }
            return notes;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    static String vibeGoal(TreatmentDirector.Treatment treatment, BeatAnalysis.Beats beats,
                                   DirectorPipeline.Shot shot) {
        if (treatment == null || !treatment.vibe()) {
            return "";
        }
        StringBuilder extra = new StringBuilder("；Vibe 模式开启。");
        if (treatment.noNarration()) {
            extra.append("无旁白模式：字幕承担叙事，关键结论大字呈现并停留 ≥1 秒。");
        }
        if (beats != null && !beats.times().isEmpty()) {
            // 只给本镜头时间窗内的节拍（相对镜头起点）
            List<String> local = beats.times().stream()
                .filter(t -> t >= shot.startMs() / 1000.0 && t < shot.endMs() / 1000.0)
                .map(t -> String.format(Locale.ROOT, "%.2f", t - shot.startMs() / 1000.0))
                .toList();
            if (!local.isEmpty()) {
                extra.append("节拍时刻（秒，相对镜头起点）：").append(String.join("、", local))
                    .append("；关键视觉冲击落在节拍上。");
            }
        }
        return extra.toString();
    }

    static String visualWorldGoal(TreatmentDirector.Treatment treatment) {
        if (treatment == null) {
            return "";
        }
        StringBuilder extra = new StringBuilder();
        try {
            JsonNode visual = JSON.readTree(treatment.visual());
            String motif = visual.path("motif").asString("");
            if (!motif.isBlank()) {
                extra.append("；整片视觉母题：").append(motif).append("——本镜头必须延续这个母题。");
            }
            JsonNode lensNotes = visual.path("lensNotes");
            if (lensNotes.isArray() && !lensNotes.isEmpty()) {
                List<String> notes = new ArrayList<>();
                for (JsonNode note : lensNotes) {
                    notes.add(note.asString(""));
                }
                extra.append("；整片镜头语言：").append(String.join("；", notes)).append("。");
            }
            String motion = visual.path("motionDiscipline").asString("");
            if (!motion.isBlank()) {
                extra.append("；运动纪律：").append(motion);
            }
        } catch (RuntimeException e) {
            // visual 段解析失败即不带母题约束——Treatment 校验已保证格式，这里只是防御
        }
        return extra.toString();
    }

    static String storyTemplateGoal(TreatmentDirector.Treatment treatment) {
        if (treatment == null) {
            return "";
        }
        return switch (treatment.storyTemplate()) {
            case "riddle" -> "；整片是猜谜片结构：先呈现现象让观众猜，画面埋线索但不提前揭底。";
            case "dilemma" -> "；整片是两难片结构：把选择的两面都摆出来，画面给对比不替观众站队。";
            case "pain_point" -> "；整片是痛点原理片结构：先让观众认出熟悉的困境，再揭示背后的机制。";
            case "single_thread" -> "；整片是一条主线片结构：一个主体贯穿到底，镜头间是它的变化不是换话题。";
            case "quest" -> "；整片是闯关片结构：镜头像关卡，一镜解决一个层次，难度或信息量递进。";
            case "montage" -> "；整片是六面轮转片结构：同一主题换角度切片，镜头间是并列不是递进。";
            default -> "";
        };
    }

    static String withRepairNote(JsonNode report, String note) {
        ObjectNode screenshot = (ObjectNode) report.path("screenshot");
        screenshot.put("reason", note + screenshot.path("reason").asString(""));
        return report.toString();
    }

    static java.util.Map<Integer, DatasetVisualFocus.Focus> focusMap(JsonNode script, JsonNode dataset) {
        java.util.Map<Integer, DatasetVisualFocus.Focus> focus = new java.util.LinkedHashMap<>();
        JsonNode scenes = script.path("scenes");
        if (!scenes.isArray() || dataset == null) {
            return focus;
        }
        for (int index = 0; index < scenes.size(); index++) {
            try {
                focus.put(index + 1, DatasetVisualFocus.forScene(scenes.get(index), dataset));
            } catch (RuntimeException e) {
                // 焦点算不出来就当这一段没有焦点证据，不让审稿整体失败。
                log.warn("第 {} 段的画面焦点无法解析：{}", index + 1, e.getMessage());
            }
        }
        return focus;
    }
}
