package org.dromara.heron.service.impl.shared.production;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.agentscope.agent.DirectorRepairAgent;
import org.dromara.heron.agentscope.agent.ShotDirectorAgent;
import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.*;
import org.dromara.heron.domain.vo.MediaAssetSelectionVo;
import org.dromara.heron.domain.vo.ProductionArtifactVo;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.enums.ProductionBizType;
import org.dromara.heron.service.ProductionStageReporter;
import org.dromara.heron.service.contract.NewsNarrationTiming;
import org.dromara.heron.service.contract.ProductionGate;
import org.dromara.heron.service.impl.dataset.DatasetPlaceholders;
import org.dromara.heron.service.impl.shared.media.BgmCatalog;
import org.dromara.heron.service.impl.shared.media.NewsCover;
import org.dromara.heron.service.impl.shared.media.SoundCueMixer;
import org.dromara.heron.service.impl.shared.media.SubtitleBurn;
import org.dromara.heron.service.impl.shared.research.ContentProfileWriter;
import org.dromara.heron.service.impl.shared.support.ProductionArtifactService;
import org.dromara.heron.service.impl.shared.support.ProductionProcessService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.TreeMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.dromara.heron.service.impl.shared.production.DeliveryFiles.*;
import static org.dromara.heron.service.impl.shared.production.NewsCompositionStage.*;
import static org.dromara.heron.service.impl.shared.production.NewsDirectorStage.withRepairNote;
import static org.dromara.heron.service.impl.shared.production.ProductionGates.*;

/** 单条成片的交付编排：准备输入、配音、渲染、闸门、审稿与返工、产物落库。 */
@Slf4j
public final class NewsDeliveryOrchestrator {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ProductionArtifactService artifacts;
    private final ProductionProcessService processes;
    private final HeronProductionProperties properties;
    private final HeronNewsProperties newsProperties;
    private final ProductionStageReporter stages;
    private final ShotDirectorAgent shotDirector;
    private final DirectorRepairAgent repairAgent;
    private final TreatmentDirector treatmentDirector;
    private final BeatAnalysis beatAnalysis;
    private final NewsRenderStage renderStage;
    private final NewsAudioStage audioStage;
    private final NewsAssetStage assetStage;
    private final NewsDirectorExecutionStage directorExecutionStage;
    private final NewsQualityStage qualityStage;
    private final NewsRepairStage repairStage;

    public NewsDeliveryOrchestrator(ProductionArtifactService artifacts, ProductionProcessService processes,
                                    HeronProductionProperties properties, HeronNewsProperties newsProperties,
                                    ProductionStageReporter stages, ShotDirectorAgent shotDirector,
                                    DirectorRepairAgent repairAgent, TreatmentDirector treatmentDirector,
                                    BeatAnalysis beatAnalysis, NewsRenderStage renderStage, NewsAudioStage audioStage,
                                    NewsAssetStage assetStage, NewsDirectorExecutionStage directorExecutionStage,
                                    NewsQualityStage qualityStage, NewsRepairStage repairStage) {
        this.artifacts = artifacts;
        this.processes = processes;
        this.properties = properties;
        this.newsProperties = newsProperties;
        this.stages = stages;
        this.shotDirector = shotDirector;
        this.repairAgent = repairAgent;
        this.treatmentDirector = treatmentDirector;
        this.beatAnalysis = beatAnalysis;
        this.renderStage = renderStage;
        this.audioStage = audioStage;
        this.assetStage = assetStage;
        this.directorExecutionStage = directorExecutionStage;
        this.qualityStage = qualityStage;
        this.repairStage = repairStage;
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static Path write(Path file, String content) {
        try {
            return Files.writeString(file, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    public static String coverUrl(long workId, long versionId, String artifactId) {
        return "/heron/newsWork/" + workId + "/versions/" + versionId + "/preview/" + artifactId;
    }

    private BgmCatalog.Pick pickBgm(JsonNode script, JsonNode input, ProductionRunVo run) {
        Path dir = BgmCatalog.directory();
        if (dir == null) {
            return new BgmCatalog.Pick(null, null, "配乐目录不存在，本期无配乐", new TreeMap<>());
        }
        BgmCatalog.Story story = BgmCatalog.storyOf(script, lineOf(input));
        return BgmCatalog.pick(BgmCatalog.load(dir), dir, story.line(), story.emotion(), story.rhythm(),
            run.inputJson());
    }

    private void timeComposition(Path composition, List<NewsNarrationTiming.Span> timeline, double totalSeconds) {
        write(composition.resolve("index.html"),
            applyTimeline(read(composition.resolve("index.html")), timeline, totalSeconds));
    }

    private static String lineOf(JsonNode input) {
        return switch (input.path("kind").asString("")) {
            case "data_board" -> EditorialSelection.DATA_BOARD;
            case "trend" -> EditorialSelection.TREND_INSIGHT;
            case "knowledge_explainer" -> EditorialSelection.KNOWLEDGE_EXPLAINER;
            default -> EditorialSelection.NEWS_EXPLAINER;
        };
    }

    private static int[] templateSize(Path templateDir) {
        try {
            JsonNode config = JSON.readTree(read(templateDir.resolve("template.config.json")));
            int width = config.path("width").asInt(0);
            int height = config.path("height").asInt(0);
            if (width <= 0 || height <= 0 || width > 8192 || height > 8192) {
                throw new HeronBusinessException(409, "news_decode_failed", "模板画布尺寸声明不合法");
            }
            return new int[]{width, height};
        } catch (RuntimeException e) {
            if (e instanceof HeronBusinessException business) {
                throw business;
            }
            throw new HeronBusinessException(409, "news_decode_failed", "模板画布尺寸声明不可读", e);
        }
    }

    private static String assetManifest(Path composition, JsonNode locked) {
        return assetManifest(composition, locked, List.of(), null);
    }

    private static String assetManifest(Path composition, JsonNode locked, List<MediaAssetSelectionVo> selections,
                                        JsonNode inherited) {
        Map<String, Object> manifest = new TreeMap<>();
        manifest.put("locked", locked);
        Path storyboard = composition.resolve("storyboard.json");
        if (locked.has("profileId")) {
            manifest.put("director", JSON.readTree(read(storyboard)));
        }
        Map<String, Map<String, Object>> files = new TreeMap<>();
        for (Map<String, Object> file : fileHashes(composition)) {
            files.put((String) file.get("path"), file);
        }
        Set<String> reused = selections.stream().map(MediaAssetSelectionVo::getImageValue)
            .filter(value -> value != null && !value.isBlank()).collect(java.util.stream.Collectors.toSet());
        if (inherited != null && inherited.path("files").isArray()) {
            for (JsonNode file : inherited.path("files")) {
                String path = file.path("path").asString("");
                if (reused.contains(path) && !files.containsKey(path)) {
                    files.put(path, JSON.convertValue(file, Map.class));
                }
            }
        }
        manifest.put("files", new ArrayList<>(files.values()));
        manifest.put("mediaSelections", JSON.readTree(JSON.writeValueAsString(selections)));
        return JSON.writeValueAsString(manifest);
    }

    private static List<Map<String, Object>> fileHashes(Path composition) {
        List<Map<String, Object>> hashes = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(composition)) {
            for (Path file : paths.filter(Files::isRegularFile).sorted().toList()) {
                Map<String, Object> entry = new TreeMap<>();
                entry.put("path", composition.relativize(file).toString().replace('\\', '/'));
                entry.put("sha256", sha256(file));
                entry.put("bytes", Files.size(file));
                hashes.add(entry);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return hashes;
    }

    ProductionResultVo deliver(ProductionRunVo run, NewsProductionPipeline.LaneInput lane, NewsProductionPipeline.ReviewOutcome review, JsonNode script,
                               NewsProductionPipeline.DataInput evidence, JsonNode trendDoc, String citations) {
        JsonNode input = lane.snapshot();
        JsonNode locked = input.path("assets");
        var profile = lane.profile();
        var gates = lane.gates();
        JsonNode dataset = evidence == null ? null : evidence.dataset();
        var fetched = evidence == null ? null : evidence.fetched();
        boolean datasetLine = evidence != null;
        Path work = artifacts.prepareWorkDirectory(run);
        Path templateDir = profile == null ? renderStage.templateDir(locked.path("templateKey").asString("")) : null;
        Path composition = profile == null ? renderStage.copyTemplate(work, templateDir) : DirectorPipeline.prepare(work, profile);
        // 占位稿入库供 data 闸复核；TTS 与模板用解析后的可读文本。
        JsonNode renderScript = datasetLine ? DatasetPlaceholders.resolve(script, dataset, trendDoc) : script;
        // 解说线的图片场景由 V5 selector 选定许可素材，下载到工作目录后交给模板。
        List<MediaAssetSelectionVo> mediaSelections = new ArrayList<>();
        Map<String, String> images = datasetLine ? Map.of()
            : assetStage.materializeImages(composition, renderScript, input, mediaSelections);
        gates.addAll(mediaSelections.stream().map(ProductionGates::mediaAssetGate).toList());
        if (profile == null) {
            Set<String> declared = declaredVariables(templateDir);
            String variables = datasetLine
                ? dataTemplateVariables(script, dataset, trendDoc, declared)
                : templateVariables(renderScript, images, declared);
            write(work.resolve(VARS_FILE), variables);
            gates.add(assetsGate(composition, locked, templateDir));
            gates.add(sceneTypeGate(script, templateDir));
            write(composition.resolve("index.html"), bindVariablesString(read(composition.resolve("index.html")), variables));
        } else {
            gates.add(new ProductionGate("assets", "assets#profileSha256", "Profile 与共用渲染资产均与冻结摘要一致",
                Map.of("profileVersion", profile.version(), "profileMatched", true)));
        }

        // 整片创意规划提前到 voice 之前：noNarration 决定要不要 TTS，不能先合成再决定不用。
        TreatmentDirector.Treatment treatment = null;
        if (profile != null && treatmentDirector.enabled()) {
            try {
                treatment = treatmentDirector.plan(JSON.writeValueAsString(renderScript),
                    dataset == null ? null : JSON.writeValueAsString(dataset), profile,
                    ProductionBizType.fromKind(input.path("kind").asString("")),
                    input.path("editorial").path("storyAngle").asString(""));
                write(composition.resolve("treatment.json"), JSON.writeValueAsString(Map.of(
                    "narrative", JSON.readTree(treatment.narrative()),
                    "visual", JSON.readTree(treatment.visual()),
                    "shots", treatment.shots())));
            } catch (RuntimeException e) {
                log.warn("整片创意规划未完成，回退确定性分镜（versionId={}）：{}", run.versionId(), e.toString());
            }
        }
        boolean noNarration = treatment != null && treatment.noNarration();

        Path voice = composition.resolve(VOICE_FILE);
        double audioSeconds;
        String vtt;
        List<NewsNarrationTiming.Span> timeline;
        if (noNarration) {
            // 无旁白模式：跳过 TTS，时间轴按脚本声明时长估算，字幕从脚本场景文本生成
            stages.beginStage(run, "voice", 25);
            audioSeconds = estimateScriptSeconds(renderScript);
            vtt = scriptToVtt(renderScript, audioSeconds);
            write(composition.resolve(SUBTITLES_FILE), vtt);
            // 空音轨：混音时 BGM 是唯一音源，不需要旁白文件
            renderStage.writeSilentAudio(run, work, voice, audioSeconds);
            timeline = NewsNarrationTiming.align(renderScript, JSON.readTree(subtitleJson(vtt)),
                Math.round(audioSeconds * 1000));
            log.info("无旁白模式：跳过 TTS，时间轴按脚本估算 {}s（versionId={}）", audioSeconds, run.versionId());
        } else {
            stages.beginStage(run, "voice", 25);
            audioStage.speak(run, work, renderScript, input.path("assets").path("voiceKey").asString(""));
            audioSeconds = renderStage.probeDuration(run, voice);
            gates.add(voiceGate(voice, audioSeconds));
            vtt = read(composition.resolve(SUBTITLES_FILE));
            timeline = NewsNarrationTiming.align(renderScript, JSON.readTree(subtitleJson(vtt)),
                Math.round(audioSeconds * 1000));
            gates.add(subtitleGate(composition.resolve(SUBTITLES_FILE), audioSeconds, timeline));
        }
        String subtitles = subtitleJson(vtt);
        SubtitleBurn.Prepared burnedSubtitles = newsProperties.getSubtitles().isBurn()
            ? SubtitleBurn.prepare(work, profile == null ? renderStage.profileDir(input) : composition, vtt) : null;

        stages.beginStage(run, "render", 45);
        JsonNode subtitleNodes = JSON.readTree(subtitles);
        SoundCueMixer.Result sound = audioStage.renderSoundCues(run, work, timeline, subtitleNodes, renderScript);
        gates.addAll(sound.checks().stream().map(ProductionGates::soundCueGate).toList());
        // BGM 在节拍分析之前选定：节拍要踩的是正式配乐，不是音效床（sfx-bed 是事件音不是音乐）。
        // 选中的 BGM 同时喂给节拍分析与后续混音，保证「分析的就是最终混进去的那首」。
        BgmCatalog.Pick bgmPick = pickBgm(renderScript, input, run);
        // Vibe 节拍分析：BGM 有清晰节拍时给镜头任务卡带 beatTimes，视觉冲击落节拍
        BeatAnalysis.Beats beats = null;
        if (treatment != null && treatment.vibe() && bgmPick.file() != null) {
            try {
                beats = beatAnalysis.analyze(run, work, bgmPick.file());
                write(composition.resolve("beats.json"), JSON.writeValueAsString(beats));
                log.info("节拍分析 tempo={}s 共 {} 拍（versionId={}）", beats.tempo(), beats.times().size(), run.versionId());
            } catch (RuntimeException e) {
                log.warn("节拍分析未完成，镜头不带节拍同步（versionId={}）：{}", run.versionId(), e.toString());
            }
        }
        // 镜头数错配不能整片失败：Treatment 与实测旁白段数对不上时降级确定性分镜，
        // 规划是自由度不是可用性依赖（错配只说明这一版规划不可用，不说明这条片子不可交付）
        List<DirectorPipeline.Shot> shots = List.of();
        if (profile != null) {
            try {
                shots = DirectorPipeline.storyboard(renderScript, dataset, images, timeline, profile, treatment);
            } catch (HeronBusinessException e) {
                if (treatment == null || !"news_director_storyboard".equals(e.getCode())) {
                    throw e;
                }
                log.warn("导演规划与实测旁白段数不匹配，回退确定性分镜（versionId={}）：{}", run.versionId(), e.getMessage());
                treatment = null;
                shots = DirectorPipeline.storyboard(renderScript, dataset, images, timeline, profile, null);
            }
        }
        List<DirectorVisualRework.Sample> samples = shots.isEmpty() ? List.of() : DirectorVisualRework.samples(shots, SHEET_TILES);
        if (profile == null) {
            timeComposition(composition, timeline, audioSeconds);
        } else {
            DirectorPipeline.compose(composition, profile, renderScript, dataset, shots);
            if (shotDirector.enabled()) {
                directorExecutionStage.composeAgentShots(run, composition, profile, renderScript, dataset, shots, treatment, beats);
            }
        }
        JsonNode check = renderStage.checkComposition(run, work, COMPOSITION_DIR);
        long renderStartedAt = System.nanoTime();
        renderStage.render(run, work, profile == null, COMPOSITION_DIR, RAW_FILE);
        long renderMs = (System.nanoTime() - renderStartedAt) / 1_000_000L;
        gates.add(renderGate(work.resolve(RAW_FILE), renderMs, audioSeconds));
        int[] canvas = profile == null ? templateSize(templateDir) : new int[]{profile.width(), profile.height()};
        gates.add(decodeGate(renderStage.decode(run, work.resolve(RAW_FILE)), audioSeconds, canvas[0], canvas[1]));

        stages.beginStage(run, "finalize", 85);
        var audio = audioStage.mixAndTag(run, work, timeline.get(timeline.size() - 1), sound.bed(), renderScript,
            input, burnedSubtitles, bgmPick);
        gates.add(audio.gate());
        Path finalFile = audio.finalFile();
        if (burnedSubtitles != null) {
            gates.add(SubtitleBurn.verify(processes, run, work, RAW_FILE, FINAL_FILE, burnedSubtitles));
        }
        gates.add(renderStage.aigcMetadataGate(run, finalFile));
        Path sheet = renderStage.contactSheet(run, work, finalFile, work.resolve(SHEET_FILE), samples);
        gates.add(visualGate(check, sheet));
        gates.add(renderStage.videoSignalGate(run, work, finalFile));
        NewsCover.Result cover = newsProperties.getCover().isEnabled()
            ? NewsCover.create(processes, run, work, finalFile, canvas[0], canvas[1], timeline.get(0)) : null;
        if (cover != null) {
            gates.add(cover.gate());
        }
        gates.add(aigcVisibleGate(check, composition));
        gates.sort((left, right) -> left.gate().compareTo(right.gate()));

        String checks = gateJson(gates);
        String qualityReport = qualityStage.qualityReport(run, script, dataset, checks, subtitles, sheet, profile);
        ObjectNode visualRework = null;
        if (profile != null && qualityReport != null) {
            ObjectNode originalReport = (ObjectNode) JSON.readTree(qualityReport);
            JsonNode before = originalReport.path("screenshot");
            if ("needs_review".equals(before.path("verdict").asString(""))) {
                visualRework = JSON.createObjectNode();
                visualRework.set("before", before.deepCopy());
                var candidates = DirectorVisualRework.candidates(originalReport, samples);
                if (candidates.isEmpty()) {
                    visualRework.put("status", "manual_only");
                } else {
                    var patch = candidates.getFirst();
                    visualRework.put("planner", "rules");
                    try {
                        if (candidates.size() > 1 && repairAgent != null && repairAgent.enabled()) {
                            var choice = repairAgent.choose(run, JSON.writeValueAsString(candidates), candidates.size());
                            if (Thread.currentThread().isInterrupted()) {
                                throw new HeronBusinessException(409, "visual_rework_interrupted", "视觉返工已中断");
                            }
                            if (choice.isPresent()) patch = candidates.get(choice.getAsInt());
                            visualRework.put("planner", choice.isPresent() ? "agentscope" : "rules_after_agent_failed");
                        }
                        visualRework.set("patch", JSON.valueToTree(patch));
                        var repair = repairStage.renderRepair(run, work, profile, composition, script, renderScript, dataset, shots,
                            samples, patch, finalFile, burnedSubtitles, audioSeconds, subtitles, gates, timeline.getFirst());
                        visualRework.set("after", repair.report().path("screenshot"));
                        if (DirectorVisualRework.accepted(repair.report())) {
                            visualRework.put("status", "accepted");
                            finalFile = repair.finalFile();
                            sheet = repair.sheet();
                            composition = repair.composition();
                            checks = repair.checks();
                            cover = repair.cover();
                            qualityReport = withRepairNote(repair.report(), "已自动返工并复检通过：" + patch.shotId() + "。 ");
                        } else {
                            visualRework.put("status", "reverted");
                            visualRework.put("reason", "vision_not_passed");
                            qualityReport = withRepairNote(originalReport, "返工未通过视觉复审，保留原片。 ");
                        }
                    } catch (IOException | RuntimeException e) {
                        if (Thread.currentThread().isInterrupted()) {
                            throw new HeronBusinessException(409, "visual_rework_interrupted", "视觉返工已中断", e);
                        }
                        visualRework.put("status", "reverted");
                        visualRework.put("reason", e instanceof HeronBusinessException business ? business.getCode() : "visual_rework_failed");
                        qualityReport = withRepairNote(originalReport, "返工未通过技术检查，保留原片。 ");
                        log.warn("视觉返工回退：versionId={} shot={} reason={}", run.versionId(), patch.shotId(),
                            visualRework.path("reason").asString());
                    }
                }
            }
        }
        String manifest = assetManifest(composition, locked, mediaSelections, null);
        if (!samples.isEmpty()) {
            ObjectNode directorManifest = (ObjectNode) JSON.readTree(manifest);
            directorManifest.set("contactSheetSamples", JSON.valueToTree(samples));
            if (visualRework != null) directorManifest.set("visualRework", visualRework);
            manifest = directorManifest.toString();
        }
        List<ProductionArtifactVo> files = new ArrayList<>(List.of(
            artifacts.finalizeFile(run, "mp4", finalFile, "video/mp4"),
            artifacts.finalizeFile(run, "contact_sheet", sheet, "image/png"),
            artifacts.finalizeFile(run, "script", write(work.resolve("script.json"), JSON.writeValueAsString(script)),
                "application/json"),
            artifacts.finalizeFile(run, "subtitles", write(work.resolve("subtitles.json"), subtitles), "application/json"),
            artifacts.finalizeFile(run, "checks", write(work.resolve("checks.json"), checks), "application/json"),
            artifacts.finalizeFile(run, "asset_manifest",
                write(work.resolve("asset-manifest.json"), manifest),
                "application/json")));
        if (cover != null) {
            ProductionArtifactVo coverArtifact = artifacts.finalizeFile(run, "cover", cover.cover(), "image/png");
            files.add(coverArtifact);
            files.add(artifacts.finalizeFile(run, "cover_thumb", cover.thumb(), "image/png"));
        }
        if (fetched != null) {
            files.add(fetched.artifact());
        }
        if (trendDoc != null) {
            files.add(artifacts.finalizeFile(run, "trend",
                write(work.resolve("trend.json"), JSON.writeValueAsString(trendDoc)), "application/json"));
        }
        if (citations != null) {
            files.add(artifacts.finalizeFile(run, "citations", write(work.resolve("citations.json"), citations),
                "application/json"));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sourceVersionId", run.versionId());
        result.put("artifactManifestSha256", DigestUtil.sha256Hex(JSON.writeValueAsString(files)));
        if (cover != null) {
            ProductionArtifactVo coverArtifact = files.stream().filter(file -> "cover".equals(file.kind())).findFirst().orElseThrow();
            result.put("coverUrl", coverUrl(run.bizId(), run.versionId(), coverArtifact.artifactId()));
        }
        if (burnedSubtitles != null) {
            result.put("subtitlesBurned", true);
        }
        result.put("script", script);
        if (!mediaSelections.isEmpty()) {
            result.put("mediaSelections", JSON.readTree(JSON.writeValueAsString(mediaSelections)));
        }
        // 审稿结论必须随结果落盘：自动发布只认这条记录，内存里通过一次不算数
        result.put("editorialReview", JSON.readTree(review.record));
        if (dataset != null) {
            result.put("dataset", dataset);
        }
        // 趋势判定随结果落盘：报告、复盘与前端都读这份，不从旁白里反推
        if (trendDoc != null) {
            result.put("trend", trendDoc);
        }
        result.put("durationMs", (long) Math.round(audioSeconds * 1000));
        result.put("checks", JSON.readTree(checks));
        if (qualityReport != null) {
            result.put("qualityReport", JSON.readTree(qualityReport));
        }
        String contentProfile = ContentProfileWriter.writeJson(review.hookType, script);
        if (contentProfile != null) {
            result.put("contentProfile", JSON.readTree(contentProfile));
        }
        return new ProductionResultVo(files, JSON.writeValueAsString(result));
    }
}
