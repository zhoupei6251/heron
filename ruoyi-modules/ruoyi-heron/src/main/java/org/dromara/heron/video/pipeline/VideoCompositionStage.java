package org.dromara.heron.video.pipeline;

import cn.hutool.core.util.EscapeUtil;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.video.media.VideoNarrationTiming;
import org.dromara.heron.video.evidence.dataset.DatasetPlaceholders;
import org.dromara.heron.video.evidence.dataset.DatasetScriptContract;
import org.dromara.heron.video.evidence.dataset.DatasetVisualFocus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import static org.dromara.heron.video.pipeline.VideoAudioStage.round2;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 模板变量、时间轴与字幕 JSON 的纯合成逻辑；不持有流水线状态。 */
public final class VideoCompositionStage {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_SCENE_SLOTS = 6;
    private static final Pattern CUE = Pattern.compile(
        "(?m)^(\\d+):(\\d+):(\\d+)[.,](\\d+) --> (\\d+):(\\d+):(\\d+)[.,](\\d+)[^\\r\\n]*\\r?\\n"
            + "([\\s\\S]*?)(?=\\r?\\n\\s*\\r?\\n|\\z)");

    private VideoCompositionStage() {
    }

    /** 生成模板变量：标题、结尾、来源与最多 6 段场景的文本，不绑定配图。 */
    public static String templateVariables(JsonNode script) {
        return templateVariables(script, Map.of(), java.util.Set.of());
    }

    /** 生成模板变量并绑定每段配图 URL；下标从 1 开始对应 sceneN_image。 */
    public static String templateVariables(JsonNode script, Map<String, String> images) {
        return templateVariables(script, images, java.util.Set.of());
    }

    /**
     * 生成模板变量，并只保留模板声明过的键，配合渲染器的 {@code --strict-variables}。
     *
     * @param declared 模板 {@code data-composition-variables} 声明的变量 id；空集表示不裁剪
     */
    public static String templateVariables(JsonNode script, Map<String, String> images, java.util.Set<String> declared) {
        JsonNode scenes = script.path("scenes");
        Map<String, Object> vars = new TreeMap<>();
        vars.put("title", script.path("title").asString(""));
        vars.put("closing", script.path("closing").asString(""));
        vars.put("source_name", script.path("source_name").asString(""));
        vars.put("scene_count", Math.min(scenes.size(), MAX_SCENE_SLOTS));
        for (int index = 0; index < Math.min(scenes.size(), MAX_SCENE_SLOTS); index++) {
            JsonNode scene = scenes.get(index);
            vars.put("scene" + (index + 1) + "_lead", scene.path("lead").asString(""));
            vars.put("scene" + (index + 1) + "_body", scene.path("body").asString(""));
            // 模板为每个场景都声明了 data-var-src，--strict-variables 要求全部有值。
            // 无图的场景给空串，模板的 has-image 判断据此保持关闭。
            vars.put("scene" + (index + 1) + "_image", images.getOrDefault(String.valueOf(index + 1), ""));
            // 场景类型是渲染信号，不只是契约层的分类：模板按它切换版式变体
            vars.put("scene" + (index + 1) + "_type", scene.path("scene_type").asString(""));
            // 分镜另两件：叙事节点给版式一条辅线，上屏文字与旁白解耦
            vars.put("scene" + (index + 1) + "_beat", scene.path("beat").asString(""));
            vars.put("scene" + (index + 1) + "_text", scene.path("on_screen_text").asString(""));
        }
        if (!declared.isEmpty()) {
            vars.keySet().retainAll(declared);
        }
        return JSON.writeValueAsString(vars);
    }

    /** 数据看板模板变量：在普通场景变量上追加图表类型、数据集快照与逐段视觉焦点。 */
    public static String dataTemplateVariables(JsonNode script, JsonNode dataset) {
        return dataTemplateVariables(script, dataset, java.util.Set.of());
    }

    /** 数据看板模板变量，并只保留模板声明过的键。 */
    public static String dataTemplateVariables(JsonNode script, JsonNode dataset, java.util.Set<String> declared) {
        return dataTemplateVariables(script, dataset, null, declared);
    }

    /**
     * 数据看板模板变量：先解析 {@code {{data.*}}} 占位符，再追加 chart、dataset_json 与 sceneN_focus。
     *
     * @param trend 趋势判定；无趋势线时为 {@code null}
     */
    public static String dataTemplateVariables(JsonNode script, JsonNode dataset, JsonNode trend,
                                        java.util.Set<String> declared) {
        ObjectNode vars = (ObjectNode) JSON.readTree(templateVariables(DatasetPlaceholders.resolve(script, dataset, trend),
            Map.of(), declared));
        vars.put("chart", DatasetScriptContract.chartFor(dataset.path("shape").asString("")));
        vars.put("dataset_json", dataset.toString());
        for (int index = 0; index < script.path("scenes").size(); index++) {
            vars.put("scene" + (index + 1) + "_focus", JSON.writeValueAsString(
                DatasetVisualFocus.forScene(script.path("scenes").get(index), dataset)));
        }
        if (!declared.isEmpty()) {
            java.util.List<String> extra = new ArrayList<>();
            for (String key : vars.propertyNames()) {
                if (!declared.contains(key)) {
                    extra.add(key);
                }
            }
            extra.forEach(vars::remove);
        }
        return JSON.writeValueAsString(vars);
    }

    /** 读取模板 {@code data-composition-variables} 声明的变量 id；声明缺失或不可解析时返回空集。 */
    static java.util.Set<String> declaredVariables(java.nio.file.Path templateDir) {
        java.nio.file.Path index = templateDir.resolve("index.html");
        if (!java.nio.file.Files.isRegularFile(index)) {
            return java.util.Set.of();
        }
        String marker = "data-composition-variables='";
        try {
            String html = java.nio.file.Files.readString(index, java.nio.charset.StandardCharsets.UTF_8);
            int at = html.indexOf(marker);
            if (at < 0) {
                return java.util.Set.of();
            }
            int start = at + marker.length();
            int end = html.indexOf('\'', start);
            if (end < 0) {
                return java.util.Set.of();
            }
            java.util.Set<String> out = new java.util.LinkedHashSet<>();
            JSON.readTree(html.substring(start, end)).forEach(item -> {
                String id = item.path("id").asString("");
                if (!id.isBlank()) {
                    out.add(id);
                }
            });
            return out;
        } catch (RuntimeException | java.io.IOException e) {
            return java.util.Set.of();
        }
    }

    /**
     * 把真实稿件写回模板的变量声明，渲染器据此读到每段文本；模板没声明的变量直接拒绝，
     * 避免「稿子里有、画面上没有」的静默丢失。
     */
    public static String bindVariablesString(String html, String variablesJson) {
        Matcher attribute = Pattern.compile("\\bdata-composition-variables\\s*=\\s*(['\"])(.*?)\\1", Pattern.DOTALL)
            .matcher(html);
        if (!attribute.find()) {
            throw new HeronBusinessException(409, "news_variables_invalid", "模板没有变量声明，无法检查真实稿件");
        }
        JsonNode declarations;
        JsonNode values;
        try {
            declarations = JSON.readTree(EscapeUtil.unescapeHtml4(attribute.group(2)));
            values = JSON.readTree(variablesJson);
        } catch (RuntimeException e) {
            throw new HeronBusinessException(409, "news_variables_invalid", "模板声明或真实变量不是有效 JSON");
        }
        if (declarations == null || values == null || !declarations.isArray() || !values.isObject()) {
            throw new HeronBusinessException(409, "news_variables_invalid", "模板声明必须为数组，真实变量必须为对象");
        }
        Set<String> remaining = new HashSet<>(values.propertyNames());
        for (JsonNode declaration : declarations) {
            if (!declaration.isObject()) {
                throw new HeronBusinessException(409, "news_variables_invalid", "模板变量声明不是对象");
            }
            String id = declaration.path("id").asString("");
            if (values.has(id)) {
                ((ObjectNode) declaration).set("default", values.get(id));
                remaining.remove(id);
            }
        }
        if (!remaining.isEmpty()) {
            throw new HeronBusinessException(409, "news_variables_invalid", "模板未声明真实变量：" + String.join("、", remaining));
        }
        String encoded = EscapeUtil.escapeHtml4(JSON.writeValueAsString(declarations)).replace("'", "&#39;");
        return html.substring(0, attribute.start(2)) + encoded + html.substring(attribute.end(2));
    }

    /** 把字幕 JSON 对齐出的时间轴写回模板：每个槽位只改 data-start / data-duration，不动画面结构。 */
    public static String timeCompositionString(String html, JsonNode script, double totalSeconds, String vtt) {
        return applyTimeline(html, VideoNarrationTiming.align(script, JSON.readTree(subtitleJson(vtt)),
            Math.round(totalSeconds * 1000)), totalSeconds);
    }

    static String applyTimeline(String html, List<VideoNarrationTiming.Span> timeline, double totalSeconds) {
        String patched = replaceTiming(html, "root", 0, totalSeconds);
        patched = replaceTiming(patched, "narration", 0, totalSeconds);
        // 常驻层也要跟成片走：模板默认 45 秒，长片超过 45 秒会整层消失。
        patched = replaceTimingIfPresent(patched, "title-card", 0, totalSeconds);
        patched = replaceTimingIfPresent(patched, "chart-slot", 0, totalSeconds);
        for (VideoNarrationTiming.Span span : timeline) {
            patched = replaceTiming(patched, span.id(), span.startMs() / 1000.0,
                (span.endMs() - span.startMs()) / 1000.0);
        }
        // 没有口播的槽位不占用成片窗口，scene_count 也已绑定为真实段数。
        for (int index = timeline.size() - 1; index < MAX_SCENE_SLOTS; index++) {
            patched = replaceTiming(patched, "scene-" + (index + 1), totalSeconds, 0.01);
        }
        return patched;
    }

    private static String replaceTiming(String html, String id, double start, double duration) {
        Matcher tag = Pattern.compile("<[a-z]+[^<>]*\\bid=\"" + id + "\"[^<>]*>").matcher(html);
        if (!tag.find()) {
            throw new HeronBusinessException(503, "news_template_broken", "模板里找不到时间轴槽位 " + id);
        }
        String open = tag.group();
        String rewritten = open.replaceAll("data-duration=\"[0-9.]+\"", "data-duration=\"" + number(duration) + "\"");
        rewritten = rewritten.replaceAll("data-start=\"[0-9.]+\"", "data-start=\"" + number(start) + "\"");
        if (rewritten.equals(open) && !open.contains("data-duration")) {
            throw new HeronBusinessException(503, "news_template_broken", "槽位 " + id + " 缺少时长属性");
        }
        return html.substring(0, tag.start()) + rewritten + html.substring(tag.end());
    }

    private static String replaceTimingIfPresent(String html, String id, double start, double duration) {
        return html.contains("id=\"" + id + "\"") ? replaceTiming(html, id, start, duration) : html;
    }

    /** 解析 VTT 为 {startMs,endMs,text} 数组；cue 级解析，不猜词级时间。 */
    public static String subtitleJson(String vtt) {
        List<Map<String, Object>> cues = new ArrayList<>();
        Matcher matcher = CUE.matcher(vtt);
        while (matcher.find()) {
            Map<String, Object> cue = new LinkedHashMap<>();
            cue.put("startMs", millis(matcher.group(1), matcher.group(2), matcher.group(3), matcher.group(4)));
            cue.put("endMs", millis(matcher.group(5), matcher.group(6), matcher.group(7), matcher.group(8)));
            cue.put("text", matcher.group(9).trim());
            cues.add(cue);
        }
        return JSON.writeValueAsString(cues);
    }

    static long millis(String hours, String minutes, String seconds, String fraction) {
        return (Long.parseLong(hours) * 3600 + Long.parseLong(minutes) * 60 + Long.parseLong(seconds)) * 1000
            + Long.parseLong((fraction + "000").substring(0, 3));
    }

    static double rate(String fraction) {
        String[] parts = fraction.split("/");
        try {
            double numerator = Double.parseDouble(parts[0]);
            double denominator = parts.length > 1 ? Double.parseDouble(parts[1]) : 1;
            return denominator <= 0 ? 0 : round2(numerator / denominator);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static double estimateScriptSeconds(JsonNode script) {
        double total = 0;
        for (JsonNode scene : script.path("scenes")) {
            double declared = scene.path("duration_s").asDouble(0);
            if (declared > 0) {
                total += declared;
            } else {
                total += sceneText(scene).length() / 4.0;
            }
        }
        String closing = script.path("closing").asString("");
        total += closing.isEmpty() ? 0 : Math.max(closing.length() / 4.0, 3);
        return Math.max(total, 30);
    }

    static String scriptToVtt(JsonNode script, double totalSeconds) {
        List<double[]> windows = new ArrayList<>();
        double declared = 0;
        for (JsonNode scene : script.path("scenes")) {
            double duration = scene.path("duration_s").asDouble(0);
            declared += duration > 0 ? duration : sceneText(scene).length() / 4.0;
        }
        String closing = script.path("closing").asString("");
        declared += closing.isEmpty() ? 0 : Math.max(closing.length() / 4.0, 3);
        double scale = declared > 0 ? totalSeconds / declared : 1;
        StringBuilder vtt = new StringBuilder("WEBVTT\n");
        double cursor = 0;
        int index = 1;
        for (JsonNode scene : script.path("scenes")) {
            double duration = scene.path("duration_s").asDouble(0);
            if (duration <= 0) {
                duration = sceneText(scene).length() / 4.0;
            }
            duration *= scale;
            vtt.append('\n').append(index++).append('\n')
                .append(vttTime(cursor)).append(" --> ").append(vttTime(cursor + duration * 0.9)).append('\n')
                .append(sceneText(scene).isBlank() ? script.path("title").asString("") : sceneText(scene)).append('\n');
            cursor += duration;
        }
        if (!closing.isBlank()) {
            vtt.append('\n').append(index).append('\n')
                .append(vttTime(cursor)).append(" --> ").append(vttTime(totalSeconds)).append('\n')
                .append(closing).append('\n');
        }
        return vtt.toString();
    }

    static String vttTime(double seconds) {
        long total = Math.round(seconds * 1000);
        return String.format(Locale.ROOT, "%02d:%02d:%02d.%03d",
            total / 3_600_000, total / 60_000 % 60, total / 1000 % 60, total % 1000);
    }

    private static String number(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }

    static String sceneText(JsonNode scene) {
        return scene.path("lead").asString("") + scene.path("body").asString("");
    }
}
