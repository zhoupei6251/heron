package org.dromara.heron.video.pipeline;

import org.dromara.heron.domain.creative.*;
import org.dromara.heron.kernel.support.ModelJson;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static org.dromara.heron.domain.creative.CreativeContracts.*;

/** 创意审片的帧坐标和模型返回契约。 */
final class CreativeReview {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int FPS = VideoSpec.VERTICAL_NO_VOICE.fps();
    private static final List<String> DIMENSIONS = List.of("visualEvent", "composition", "continuity", "pacing");
    /** C6 意见行分隔符：提示词要求全角，解析时兼容模型常用的半角竖线。 */
    private static final java.util.regex.Pattern FINDING_SEPARATOR =
        java.util.regex.Pattern.compile("[｜|]");

    private CreativeReview() { }

    /** frame 以输入文件起点为基准，atMs 始终是成片时间码。 */
    static List<DirectorVisualRework.Sample> samples(List<ShotPlan> shots, int originMs, int endMs, int perShot) {
        List<DirectorVisualRework.Sample> samples = new ArrayList<>();
        for (ShotPlan shot : shots) {
            int from = Math.ceilDiv((Math.max(shot.startMs(), originMs) - originMs) * FPS, 1000);
            int to = Math.ceilDiv((Math.min(shot.endMs(), endMs) - originMs) * FPS, 1000);
            int count = Math.min(perShot, to - from);
            for (int i = 0; i < count; i++) {
                int frame = from + (to - from) * (2 * i + 1) / (2 * count);
                samples.add(new DirectorVisualRework.Sample(frame, originMs + frame * 1000L / FPS, shot.shotId()));
            }
        }
        return List.copyOf(samples);
    }

    /** 事件帧是刻意挑选的审片点：均匀取样撞进它周围 5 帧（约 1/6 秒，同一画面）时让位。 */
    private static final int EVENT_CLEARANCE = 5;

    /** 单镜保留均匀取样，同时优先保留首个关键动作与最后一次非悬置动作的前后帧。 */
    static List<DirectorVisualRework.Sample> shotSamples(ShotPlan shot) {
        var frames = new java.util.TreeMap<Integer, DirectorVisualRework.Sample>();
        samples(List.of(shot), shot.startMs(), shot.endMs(), 3).forEach(frame -> frames.put(frame.frame(), frame));
        if (!shot.actions().isEmpty()) {
            VisualAction first = shot.actions().getFirst();
            VisualAction last = shot.actions().getLast();
            if (shot.actions().size() > 1 && isHoldAction(last)) {
                last = shot.actions().get(shot.actions().size() - 2);
            }
            // 入场即起动时没有可取的动作前帧，均匀帧已覆盖这一段。
            if (first != last && first.timeMs() > shot.startMs()) {
                addShotEventSamples(frames, shot, first);
            }
            addShotEventSamples(frames, shot, last);
        }
        return List.copyOf(frames.values());
    }

    private static void addShotEventSamples(java.util.TreeMap<Integer, DirectorVisualRework.Sample> frames,
                                            ShotPlan shot, VisualAction event) {
        int eventMs = event.timeMs() - shot.startMs();
        int lastFrame = Math.ceilDiv((shot.endMs() - shot.startMs()) * FPS, 1000) - 1;
        for (int delta : List.of(-200, ACTION_EVIDENCE_MS)) {
            int frame = Math.clamp((eventMs + delta) * FPS / 1000, 0, lastFrame);
            frames.keySet().removeIf(near -> Math.abs(near - frame) <= EVENT_CLEARANCE && near != frame);
            frames.put(frame, new DirectorVisualRework.Sample(frame, shot.startMs() + frame * 1000L / FPS, shot.shotId()));
        }
    }

    /** 开场每镜保留初态及最多三个动作结果，整个联系表只取开场截止点前的实际帧。 */
    static List<DirectorVisualRework.Sample> openingSamples(List<ShotPlan> shots) {
        var frames = new java.util.TreeMap<Integer, DirectorVisualRework.Sample>();
        for (ShotPlan shot : shots) {
            int endMs = Math.min(shot.endMs(), OPENING_MS);
            int from = Math.ceilDiv(shot.startMs() * FPS, 1000);
            int last = Math.ceilDiv(endMs * FPS, 1000) - 1;
            if (last < from) {
                continue;
            }
            addOpeningSample(frames, shot, Math.min(from + 1, last));
            var actions = shot.actions().stream()
                .filter(action -> action.timeMs() < endMs && !isHoldAction(action)).toList();
            int count = Math.min(actions.size(), 3);
            for (int i = 0; i < count; i++) {
                int index = count == 1 ? 0 : i * (actions.size() - 1) / (count - 1);
                int start = actions.get(index).timeMs();
                int at = start + ACTION_EVIDENCE_MS;
                if (index + 1 < actions.size()) {
                    at = Math.min(at, actions.get(index + 1).timeMs() - 1);
                }
                if (i == 0) {
                    int during = Math.min(at, start + ACTION_EVIDENCE_MS / 2);
                    addOpeningSample(frames, shot, Math.clamp(during * FPS / 1000, from, last));
                }
                addOpeningSample(frames, shot, Math.clamp(at * FPS / 1000, from, last));
            }
        }
        return List.copyOf(frames.values());
    }

    private static void addOpeningSample(java.util.Map<Integer, DirectorVisualRework.Sample> frames, ShotPlan shot, int frame) {
        frames.put(frame, new DirectorVisualRework.Sample(frame, frame * 1000L / FPS, shot.shotId()));
    }

    /** 保留完整覆盖范围，在整片联络表内均匀选取镜头代表帧。 */
    static List<DirectorVisualRework.Sample> filmSamples(List<ShotPlan> shots, int endMs, int limit) {
        var candidates = samples(shots, 0, endMs, 1);
        if (candidates.size() <= limit) {
            return candidates;
        }
        return java.util.stream.IntStream.range(0, limit)
            .mapToObj(i -> candidates.get(i * (candidates.size() - 1) / (limit - 1))).toList();
    }

    /** 将视觉维度、硬伤和定点返工目标绑定到本次实际取样。 */
    static QualityReport parse(String scope, String target, List<ShotPlan> shots, Path sheet,
                               List<ReviewFrame> frames, String raw) {
        JsonNode node = JSON.readTree(ModelJson.firstValue(ModelJson.unwrap(raw)));
        Verdict verdict = Verdict.valueOf(node.path("verdict").asString(""));
        var dimensions = new LinkedHashMap<String, Integer>();
        for (String dimension : DIMENSIONS) {
            JsonNode item = node.path("dimensions").path(dimension);
            int score = item.asInt(-1);
            if (!item.isIntegralNumber() || score < 0 || score > 100) {
                throw new IllegalArgumentException("审片维度缺失或超限：" + dimension);
            }
            dimensions.put(dimension, score);
        }
        double score = dimensions.values().stream().mapToInt(Integer::intValue).average().orElseThrow();
        // 三个列表缺省即空：模型在不写的时候通常是“没有”，不是“没想清楚”。
        var hard = node.has("hard") ? strings(node, "hard") : List.<String>of();
        var issues = node.has("findings") ? strings(node, "findings") : List.<String>of();
        // repairTargets 模型常省略，缺省即空，不因此判整份结论作废；开场返工依赖它点名，
        // 评委只写意见不点名时按词边界从意见文本反查（s1 不能误匹配 s10），否则返工循环直接中止。
        var targets = node.has("repairTargets")
            ? strings(node, "repairTargets").stream().distinct().toList() : List.<String>of();
        var shotIds = shots.stream().map(ShotPlan::shotId).toList();
        if (targets.isEmpty() && verdict == Verdict.REPAIR && "opening".equals(scope) && !issues.isEmpty()) {
            // C6 行格式的意见直接取行首 shotId；正文里提到的其他镜头（如「按 s1 复刻」）不算返工目标。
            var leading = issues.stream()
                .map(finding -> FINDING_SEPARATOR.split(finding, 2)[0].strip())
                .filter(shotIds::contains).distinct().toList();
            if (!leading.isEmpty()) {
                targets = leading;
            } else {
                var mentionedText = String.join("\n", issues) + "\n" + String.join("\n", hard);
                var mentioned = shotIds.stream()
                    .filter(id -> java.util.regex.Pattern.compile("\\b" + java.util.regex.Pattern.quote(id) + "\\b")
                        .matcher(mentionedText).find())
                    .toList();
                if (!mentioned.isEmpty()) {
                    targets = mentioned;
                }
            }
        }
        // 连续性与节奏是整片层面的判断，单镜只反映镜内，门槛放到 60；视觉事件与构图仍要 70。
        int minimum = "shot".equals(scope) ? 60 : 70;
        // C6：REPAIR 的意见必须能落到镜头，并写清看到/改成。不合格式按解析失败处理，
        // 交给调用方重问评委，不静默当成 PASS，也不把一条还能返工的结论整份作废。
        if (verdict == Verdict.REPAIR) {
            var sampleIds = frames == null ? List.<String>of()
                : frames.stream().map(ReviewFrame::shotId).distinct().toList();
            requireRepairFindings(issues, targets, sampleIds, shotIds, scope, target);
        }
        boolean belowThreshold = score < 80 || dimensions.get("visualEvent") < 70 || dimensions.get("composition") < 70
            || dimensions.values().stream().anyMatch(value -> value < minimum);
        if (!shotIds.containsAll(targets)
            || (verdict == Verdict.PASS && (belowThreshold || !hard.isEmpty() || !targets.isEmpty()))
            || (verdict != Verdict.PASS && hard.isEmpty() && issues.isEmpty())
            || (verdict == Verdict.REPAIR && ("shot-group".equals(scope) || "opening".equals(scope))
                && targets.isEmpty())) {
            throw new IllegalArgumentException("裁决、维度分数或返工目标不一致");
        }
        String shotId = "shot".equals(scope) ? target : targets.size() == 1 ? targets.getFirst() : null;
        List<QualityFinding> findings = new ArrayList<>();
        addFindings(findings, hard, "creative_visual_hard", "MAJOR", shotId, shotIds, sheet);
        addFindings(findings, issues, "creative_visual", verdict == Verdict.PASS ? "MINOR" : "MAJOR", shotId, shotIds, sheet);
        return new QualityReport(target, scope, verdict, score, findings,
            verdict == Verdict.REPAIR && "shot".equals(scope) ? List.of(target) : targets, frames, dimensions);
    }

    /**
     * REPAIR 的每条 finding 必须是 {@code shotId｜看到：…｜改成：…｜保留：…}。
     *
     * <p>解析层只校验 findings 里可机器判断的部分：镜头定位、分隔符、看到/改成；保留项由提示词约束。
     * hard 条目按提示词写同样的行，但解析层不卡 hard：历史硬伤常是整片级判断，卡死会把还能返工的结论整份作废。
     * 有 samples 时定位必须落在 targets 或 samples 的 shotId 上；没有 samples 时用本范围的 shotIds 兜底，
     * 仍要求单行 shotId 与看到/改成，避免把缺少取样信息的结论整份作废。
     */
    private static void requireRepairFindings(List<String> findings, List<String> targets, List<String> sampleIds,
                                               List<String> shotIds, String scope, String target) {
        boolean hasSamples = !sampleIds.isEmpty();
        List<String> known = new ArrayList<>(targets);
        // 整片范围覆盖所有镜头，取样是稀疏的：意见点名未取样的镜头也是合法意见。
        known.addAll("full-film".equals(scope) ? shotIds : hasSamples ? sampleIds : shotIds);
        if ("shot".equals(scope)) {
            known.add(target);
        }
        for (String finding : findings) {
            String[] parts = FINDING_SEPARATOR.split(finding, 2);
            String shotId = parts.length == 2 ? parts[0].strip() : "";
            if (shotId.isEmpty() || finding.contains("\n")) {
                throw new IllegalArgumentException("REPAIR 意见不是单行 shotId｜看到｜改成｜保留 格式：" + finding);
            }
            if (!known.contains(shotId)) {
                throw new IllegalArgumentException("REPAIR 意见的镜头不在本范围 targets 或 samples 里：" + finding);
            }
            if (!finding.contains("看到") || !finding.contains("改成")) {
                throw new IllegalArgumentException("REPAIR 意见缺少「看到/改成」：" + finding);
            }
        }
    }

    private static List<String> strings(JsonNode root, String field) {
        JsonNode values = root.path(field);
        if (!values.isArray()) {
            throw new IllegalArgumentException("审片列表缺失：" + field);
        }
        List<String> result = new ArrayList<>();
        for (JsonNode value : values) {
            if (!value.isString() || value.asString().isBlank()) {
                throw new IllegalArgumentException("审片列表含空项：" + field);
            }
            result.add(value.asString().strip());
        }
        return result;
    }

    private static void addFindings(List<QualityFinding> findings, List<String> items, String code, String severity,
                                    String defaultShot, List<String> shotIds, Path sheet) {
        for (String item : items) {
            String[] parts = FINDING_SEPARATOR.split(item, 2);
            String named = parts.length == 2 ? parts[0].strip() : "";
            String shotId = shotIds.contains(named) ? named : defaultShot;
            findings.add(new QualityFinding(code, severity, item.substring(0, Math.min(300, item.length())), shotId,
                sheet.getFileName().toString()));
        }
    }
}
