package org.dromara.heron.service.impl.shared.production;

import org.dromara.heron.domain.EditorialStory;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.MediaAssetSelectionVo;
import org.dromara.heron.domain.MediaAssetLicensePolicy;
import org.dromara.heron.service.contract.NewsScriptContract;
import org.dromara.heron.service.contract.NewsNarrationTiming;
import org.dromara.heron.service.contract.ProductionGate;
import org.dromara.heron.service.impl.dataset.DatasetScriptContract;
import org.dromara.heron.service.impl.dataset.DatasetStoryContract;
import org.dromara.heron.service.impl.dataset.DatasetWindowContract;
import org.dromara.heron.service.impl.dataset.DatasetPlaceholders;
import org.dromara.heron.service.impl.shared.media.ImageChecks;
import org.dromara.heron.service.impl.shared.media.AudioLoudness;
import org.dromara.heron.service.impl.shared.media.SoundCue;
import cn.hutool.crypto.digest.DigestUtil;
import org.dromara.heron.service.impl.trend.TrendAnalysis;
import org.dromara.heron.service.impl.trend.TrendContract;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.dromara.heron.service.impl.shared.production.DeliveryFiles.*;
import static org.dromara.heron.service.impl.shared.production.NewsAudioStage.round2;
import static org.dromara.heron.service.impl.shared.production.NewsAudioStage.size;
import static org.dromara.heron.service.impl.shared.production.NewsCompositionStage.rate;
import static org.dromara.heron.service.impl.shared.production.NewsCompositionStage.millis;

import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 生产闸的纯计算集合：不持有流水线状态，输入来自冻结快照与产物。 */
public final class ProductionGates {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MIN_AUDIO_SECONDS = 30;
    private static final Pattern STAMP = Pattern.compile(
        "(\\d+):(\\d+):(\\d+)[.,](\\d+) --> (\\d+):(\\d+):(\\d+)[.,](\\d+)");

    private ProductionGates() {
    }

    /**
     * 场景类型必须落在模板声明的能力里。
     *
     * <p>模板声明 supportedSceneTypes 是承诺，不是愿望清单：模型选了模板渲染不了的
     * 类型，画面和稿子就会对不上。这里在渲染前拦住，而不是渲完才发现。
     * 没有 scene_type 的段落不参与判定——那是 v1 稿，本来就只有文字。
     */
    public static ProductionGate sceneTypeGate(JsonNode script, Path templateDir) {
        java.util.Set<String> supported = supportedSceneTypes(templateDir);
        if (supported.isEmpty()) {
            // 没声明能力就不做类型约束：空集是「未声明」，不是「什么都不支持」
            Map<String, Object> none = new TreeMap<>();
            none.put("declared", 0);
            return new ProductionGate("scene_type", "template.json",
                "模板未声明场景能力，不做类型约束", none);
        }
        List<String> unsupported = new ArrayList<>();
        for (JsonNode scene : script.path("scenes")) {
            String type = scene.path("scene_type").asString("");
            if (!type.isBlank() && !supported.contains(type)) {
                unsupported.add(type);
            }
        }
        if (!unsupported.isEmpty()) {
            throw new HeronBusinessException(409, "scene_type_unsupported",
                "模板 " + templateDir.getFileName() + " 不支持场景类型：" + String.join("、", unsupported)
                    + "（声明支持：" + String.join("、", supported) + "）");
        }
        Map<String, Object> measured = new TreeMap<>();
        measured.put("declared", supported.size());
        return new ProductionGate("scene_type", "template.json",
            "场景类型必须落在模板声明的能力里", measured);
    }

    public static java.util.Set<String> supportedSceneTypes(Path templateDir) {
        Path meta = templateDir.resolve("template.json");
        if (!java.nio.file.Files.isRegularFile(meta)) {
            return java.util.Set.of();
        }
        try {
            JsonNode node = JSON.readTree(java.nio.file.Files.readString(meta, java.nio.charset.StandardCharsets.UTF_8));
            JsonNode types = node.path("supportedSceneTypes");
            if (!types.isArray() || types.isEmpty()) {
                return java.util.Set.of();
            }
            java.util.Set<String> out = new java.util.LinkedHashSet<>();
            types.forEach(item -> out.add(item.asString("")));
            return out;
        } catch (RuntimeException | java.io.IOException e) {
            // 读不到能力声明不阻断：模板本身仍由 LOCK 与版式闸判定
            return java.util.Set.of();
        }
    }

    static ProductionGate contractGate(JsonNode script, JsonNode dataset, boolean dataBoard) {
        List<String> violations = dataBoard
            ? DatasetScriptContract.violations(script, dataset)
            : NewsScriptContract.violations(script);
        if (!violations.isEmpty()) {
            throw new HeronBusinessException(409, "news_script_contract", "稿件退回写稿：" + String.join("；", violations));
        }
        return new ProductionGate("schema", "script", "字段、时长合计与重复检查全过", Map.of("violations", 0));
    }

    /**
     * 趋势闸：判定契约、方向词、推测词、证据锚点、占位符可解析全过。
     * 机器判定是唯一对外结论，旁白违背它就退稿；模型异议只进质量报告的推测区，不上画面。
     */
    static ProductionGate trendGate(JsonNode trend, JsonNode script, JsonNode dataset) {
        if (trend == null || !trend.isObject()) {
            throw new HeronBusinessException(409, "trend_contract_missing", "趋势线缺少 trend/1 判定，不能出片");
        }
        List<String> violations = new ArrayList<>(TrendContract.violations(trend, script, dataset));
        // 正文允许引用 {{trend.*}}：解析不到说明稿子引了不存在的键
        try {
            DatasetPlaceholders.resolve(script, dataset, trend);
        } catch (HeronBusinessException e) {
            violations.add(e.getMessage());
        }
        if (!violations.isEmpty()) {
            throw new HeronBusinessException(409, "trend_contract", "趋势稿退回改写：" + String.join("；", violations));
        }
        Map<String, Object> measured = new TreeMap<>();
        measured.put("points", trend.path("points").asInt(0));
        measured.put("segments", trend.path("segments").size());
        measured.put("evidence", trend.path("evidence").size());
        measured.put("directional", TrendAnalysis.directional(trend));
        measured.put("violations", 0);
        return new ProductionGate("trend", "trend.json#verdict", "方向、推测边界与证据锚点全由机器判定覆盖", measured);
    }

    static ProductionGate dataGate(JsonNode dataset, DatasetWindowContract.Window window) {
        List<String> problems = DatasetWindowContract.violations(window, dataset);
        if (!problems.isEmpty()) {
            throw new HeronBusinessException(409, "dataset_window_mismatch",
                "取数口径与冻结输入不一致：" + String.join("；", problems));
        }
        Map<String, Object> measured = new TreeMap<>();
        measured.put("dataSha", true);
        measured.put("rows", dataset.path("rows").size());
        measured.put("points", dataset.path("time_range").path("points").asInt(dataset.path("rows").size()));
        measured.put("windowFrozen", window != null);
        String reason = "快照与 facts、哈希、占位符全部重算通过";
        if (window != null) {
            measured.put("windowPoints", window.points());
            boolean same = DatasetWindowContract.sameBatch(window, dataset);
            measured.put("shaMatched", same);
            if (same) {
                reason = "取数口径与冻结输入一致，快照与 facts、哈希、占位符全部重算通过";
            } else if (window.expectedDataSha256().isBlank()) {
                reason = "取数口径与冻结输入一致，但冻结输入没有期望哈希，只能核口径不能核批次";
            } else {
                reason = "取数口径与冻结输入一致，但上游数据在选题之后更新过：期望 sha "
                    + window.expectedDataSha256() + "，实得 sha " + dataset.path("data_sha256").asString("");
            }
        }
        return new ProductionGate("data", "dataset.json", reason, measured);
    }

    /**
     * 生产期的策划复核：策划结论与生产快照必须是同一件事。
     *
     * <p>只核四个粗粒度不变量——引用还能解析、方向没翻转、覆盖没塌陷、极值没失效。
     * 策划快照与生产快照本来就可能不是同一批数据，所以不做逐点相等；两个哈希都留痕。
     */
    static ProductionGate storyGate(EditorialStory story, JsonNode dataset) {
        List<String> problems = DatasetStoryContract.evidenceViolations(story, dataset);
        if (!problems.isEmpty()) {
            throw new HeronBusinessException(409, "news_story_evidence_mismatch",
                "策划结论与生产快照对不上：" + String.join("；", problems));
        }
        Map<String, Object> measured = new TreeMap<>();
        measured.put("refsResolved", true);
        measured.put("refsTotal", story.allEvidenceRefs().size());
        measured.put("directionStable", true);
        measured.put("coverageStable", true);
        String planning = story.basis() == null ? "" : story.basis().planningDataSha256();
        return new ProductionGate("story", "dataset.json#facts",
            "策划结论的引用、方向、覆盖与极值在生产快照里成立（策划哈希 " + planning
                + "，生产哈希 " + dataset.path("data_sha256").asString("") + "）",
            measured);
    }

    static ProductionGate datasetEvidenceGate(JsonNode dataset) {
        String url = dataset.path("source_url").asString("");
        String at = dataset.path("retrieved_at").asString("");
        String sha = dataset.path("data_sha256").asString("");
        if (!url.matches("https?://\\S{1,2047}") || at.isBlank() || !sha.matches("[0-9a-f]{64}")) {
            throw new HeronBusinessException(409, "dataset_evidence_missing", "快照出处三件不完整，不能出片");
        }
        Map<String, Object> measured = new TreeMap<>();
        measured.put("dataSha", true);
        measured.put("retrievedAt", true);
        measured.put("sourceUrl", true);
        return new ProductionGate("evidence", "dataset.json:source_url", "数据集出处由快照覆盖，不信模型自述", measured);
    }

    static ProductionGate evidenceGate(JsonNode script, JsonNode input) {
        String url = script.path("source_url").asString("");
        String fetchedAt = script.path("fetched_at").asString("");
        String sha = script.path("body_sha256").asString("");
        boolean manual = "manual_topic".equals(input.path("sourceType").asString(""));
        boolean sourceMatches = url.matches("https?://\\S{1,2047}");
        if (manual) {
            var evidence = FrozenArticleService.manualBody(input);
            sourceMatches = evidence.url().equals(url) && evidence.htmlSha256().equals(sha)
                && evidence.fetchedAt().toString().equals(fetchedAt);
        }
        if (!sourceMatches || fetchedAt.isBlank() || !sha.matches("[0-9a-f]{64}")) {
            throw new HeronBusinessException(409, "news_evidence_missing", "出处三字段不完整，不能出片");
        }
        Map<String, Object> measured = new TreeMap<>();
        measured.put("bodySha", true);
        measured.put("fetchedAt", true);
        measured.put("sourceUrl", true);
        return new ProductionGate("evidence", "script.source_url", manual ? "出处与冻结的手工摘要相符" : "出处由抓取覆盖，不信模型自述", measured);
    }

    public static ProductionGate soundCueGate(SoundCue.Check check) {
        Map<String, Object> measured = JSON.convertValue(check.toMap().get("measured"), Map.class);
        boolean skip = "SKIP".equals(check.status());
        return new ProductionGate("sfx", check.toMap().get("inputLocator").toString(), check.reason(), measured,
            check.passed(), skip ? check.status() : null, skip ? check.code() : null);
    }

    static ProductionGate mediaAssetGate(MediaAssetSelectionVo selection) {
        JsonNode gate = JSON.readTree(JSON.writeValueAsString(selection.getGate()));
        boolean attributionOk = !MediaAssetLicensePolicy.requiresAttribution(selection.getLicenseCode())
            || (selection.getAttribution() != null && !selection.getAttribution().isBlank());
        String reason = attributionOk ? gate.path("reason").asString("") : "CC_BY/CC_BY_SA 素材缺少署名，拒绝发布";
        return new ProductionGate("assets", gate.path("inputLocator").asString(""), reason,
            JSON.convertValue(gate.path("measured"), Map.class), gate.path("passed").asBoolean(false) && attributionOk);
    }

    static ProductionGate renderGate(Path raw, long renderMs, double videoSeconds) {
        long bytes = size(raw);
        if (bytes <= 0) {
            throw new HeronBusinessException(503, "news_render_failed", "渲染退出 0 但没有成片文件");
        }
        Map<String, Object> measured = new TreeMap<>();
        measured.put("bytes", bytes);
        measured.put("exitCode", 0);
        // 渲染成本：一条片渲多久、每秒画面花多少毫秒。没有这组数就定不了渲染预算。
        measured.put("renderMs", renderMs);
        measured.put("videoSeconds", round2(videoSeconds));
        measured.put("msPerVideoSecond", videoSeconds > 0 ? Math.round(renderMs / videoSeconds) : 0);
        return new ProductionGate("render", RAW_FILE, "hyperframes render 退出 0 且产物非空", measured);
    }

    static ProductionGate decodeGate(JsonNode probe, double audioSeconds, int expectedWidth, int expectedHeight) {
        return decodeGate(probe, audioSeconds, RAW_FILE, expectedWidth, expectedHeight);
    }

    static ProductionGate visualGate(JsonNode check, Path sheet) {
        int errors = checkErrors(check);
        int warnings = 0;
        // check --json 的每一段是 {ok, errorCount, warningCount, findings:[…]}，计数只认它自己的计数器。
        for (String section : List.of("lint", "runtime", "layout", "contrast", "craft", "audio")) {
            warnings += check.path(section).path("warningCount").asInt(0);
        }
        int blank = ImageChecks.blankCells(sheet);
        if (!check.path("ok").asBoolean(false) || errors > 0 || blank > 0) {
            throw new HeronBusinessException(409, "news_visual_failed", "版式闸未过：errors=" + errors + " blankFrames=" + blank);
        }
        Map<String, Object> measured = new TreeMap<>();
        measured.put("blankFrames", blank);
        measured.put("checkErrors", errors);
        measured.put("checkWarnings", warnings);
        // inputLocator 与 reason 都禁含路径分隔符（NewsProductionDomain.validateChecks），只能用 # 定位。
        return new ProductionGate("visual", "composition#index.html", "check 无 error 且联络表逐格非空白", measured);
    }

    static ProductionGate aigcVisibleGate(JsonNode check, Path composition) {
        if (!Files.isRegularFile(composition.resolve("index.motion.json"))) {
            throw new HeronBusinessException(409, "news_aigc_assertion_missing", "模板缺少 AIGC 角标的 motion 断言");
        }
        JsonNode motion = check.path("motion");
        if (!motion.path("ok").asBoolean(false) || motion.path("errorCount").asInt(0) > 0) {
            throw new HeronBusinessException(409, "news_aigc_visible_failed", "AIGC 角标的 motion 断言未过");
        }
        return new ProductionGate("aigc_visible", "#aigc-badge", "角标 appearsBy 与 staysInFrame 断言随 check 一起通过",
            Map.of("badgeAssertion", true, "motionSamples", motion.path("samples").asInt(0)));
    }

    static ProductionGate assetsGate(Path composition, JsonNode locked, Path templateDir) {
        String manifestSha = sha256(composition.resolve("assets-manifest.json"));
        String fontSha = sha256(composition.resolve("fonts").resolve(FONT_NAME));
        String templateKey = templateDir.getFileName().toString();
        boolean manifestMatched = manifestSha.equals(locked.path("assetManifestSha256").asString(""));
        boolean fontMatched = fontSha.equals(locked.path("fontSha256").asString(""));
        boolean templateMatched = templateKey.equals(locked.path("templateKey").asString(""));
        if (!manifestMatched || !fontMatched || !templateMatched) {
            throw new HeronBusinessException(503, "news_assets_drifted", "模板、字体或素材清单与模板目录的 LOCK.json 声明不一致");
        }
        Map<String, Object> measured = new TreeMap<>();
        measured.put("fontMatched", fontMatched);
        measured.put("manifestMatched", manifestMatched);
        measured.put("templateMatched", templateMatched);
        return new ProductionGate("assets", "LOCK.json", "模板目录实算哈希逐项等于 LOCK.json 声明", measured);
    }

    public static String gateJson(List<ProductionGate> gates) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (ProductionGate gate : gates) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("gate", gate.gate());
            item.put("inputLocator", gate.inputLocator());
            item.put("passed", gate.passed());
            item.put("reason", gate.reason());
            item.put("measured", gate.measured());
            if (gate.status() != null) {
                item.put("status", gate.status());
                item.put("code", gate.code());
            }
            list.add(item);
        }
        return JSON.writeValueAsString(list);
    }

    static ProductionGate decodeGate(JsonNode probe, double audioSeconds, String locator,
                                   int expectedWidth, int expectedHeight) {
        int video = 0;
        int audio = 0;
        int width = 0;
        int height = 0;
        double fps = 0;
        for (JsonNode stream : probe.path("streams")) {
            String kind = stream.path("codec_type").asString("");
            if ("video".equals(kind)) {
                video++;
                width = stream.path("width").asInt(0);
                height = stream.path("height").asInt(0);
                fps = rate(stream.path("r_frame_rate").asString(""));
            } else if ("audio".equals(kind)) {
                audio++;
            }
        }
        double duration = probe.path("format").path("duration").asDouble(0);
        List<String> problems = new ArrayList<>();
        if (video != 1 || audio != 1) {
            problems.add("流数不是 1 视频 1 音频");
        }
        if (width != expectedWidth || height != expectedHeight) {
            problems.add("画面尺寸不是 " + expectedWidth + "x" + expectedHeight);
        }
        if (fps <= 0 || fps > 60) {
            problems.add("帧率异常");
        }
        if (Math.abs(duration - audioSeconds) > 2) {
            problems.add("成片与实测音频时长差超过 2 秒");
        }
        if (!problems.isEmpty()) {
            throw new HeronBusinessException(409, "news_decode_failed", String.join("；", problems));
        }
        Map<String, Object> measured = new TreeMap<>();
        measured.put("audioStreams", audio);
        measured.put("durationMs", (long) Math.round(duration * 1000));
        measured.put("fps", fps);
        measured.put("videoStreams", video);
        return new ProductionGate("decode", locator + ":streams", "容器、尺寸、流数与时长实测通过", measured);
    }

    static String sha256(Path file) {
        try (var input = Files.newInputStream(file)) {
            return DigestUtil.sha256Hex(input);
        } catch (IOException e) {
            return "";
        }
    }

    static int checkErrors(JsonNode check) {
        int errors = 0;
        for (String section : List.of("lint", "runtime", "layout", "contrast", "craft", "audio")) {
            errors += check.path(section).path("errorCount").asInt(0);
        }
        return errors;
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }


    static ProductionGate voiceGate(Path voice, double audioSeconds) {
        long bytes = size(voice);
        if (bytes <= 0 || audioSeconds <= 0) {
            throw new HeronBusinessException(503, "news_audio_failed", "配音没有产出可用音频，且不启用本地兜底");
        }
        // 声明时长不控制配音长度；低于 30 秒直接退回，靠补静音凑时长会让视频变空。
        if (audioSeconds < MIN_AUDIO_SECONDS) {
            throw new HeronBusinessException(409, "news_audio_short",
                "配音只有 " + Math.round(audioSeconds) + " 秒，低于 " + MIN_AUDIO_SECONDS + " 秒下限");
        }
        Map<String, Object> measured = new TreeMap<>();
        measured.put("audioMs", (long) Math.round(audioSeconds * 1000));
        measured.put("voiceBytes", bytes);
        return new ProductionGate("audio", VOICE_FILE, "edge-tts 退出 0、实测时长为正且不低于 30 秒", measured);
    }

    static ProductionGate subtitleGate(Path vtt, double audioSeconds, List<NewsNarrationTiming.Span> timeline) {
        String text = read(vtt);
        int cues = 0;
        long covered = 0;
        Matcher matcher = STAMP.matcher(text);
        while (matcher.find()) {
            cues++;
            covered = Math.max(covered,
                millis(matcher.group(5), matcher.group(6), matcher.group(7), matcher.group(8)));
        }
        return subtitleGate(cues, covered, audioSeconds, timeline);
    }

    static ProductionGate subtitleGate(JsonNode subtitles, double audioSeconds, List<NewsNarrationTiming.Span> timeline) {
        int cues = subtitles.size();
        long covered = 0;
        for (JsonNode cue : subtitles) {
            covered = Math.max(covered, cue.path("endMs").asLong(0));
        }
        return subtitleGate(cues, covered, audioSeconds, timeline);
    }

    static ProductionGate subtitleGate(int cues, long covered, double audioSeconds,
                                     List<NewsNarrationTiming.Span> timeline) {
        long audioMs = Math.round(audioSeconds * 1000);
        // 末条 cue 早于音频收尾是 edge-tts 的常态（尾部静音），按覆盖比例判而不是卡绝对差。
        if (cues == 0 || covered * 10 < audioMs * 9) {
            throw new HeronBusinessException(409, "news_subtitles_failed",
                "字幕 cue 缺失或覆盖不足：cues=" + cues + " coveredMs=" + covered + " audioMs=" + audioMs);
        }
        Map<String, Object> measured = new TreeMap<>();
        measured.put("audioMs", audioMs);
        measured.put("coveredMs", covered);
        measured.put("cues", cues);
        measured.put("alignedScenes", timeline.size() - 1);
        measured.put("interpolatedBoundaries", timeline.stream().filter(NewsNarrationTiming.Span::cueInterpolated).count());
        for (NewsNarrationTiming.Span span : timeline) {
            String key = "closing-slot".equals(span.id()) ? "closing" : span.id().replace("-", "");
            measured.put(key + "StartMs", span.startMs());
            measured.put(key + "EndMs", span.endMs());
        }
        return new ProductionGate("subtitles", SUBTITLES_FILE, "字幕覆盖音频九成以上，口播文本与各分镜及结尾对应", measured);
    }
}
