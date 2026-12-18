package org.dromara.heron.video.pipeline;

import org.dromara.heron.video.director.BeatAnalysis;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.video.director.DirectorRepairAgent;
import org.dromara.heron.video.director.ShotDirectorAgent;
import org.dromara.heron.config.properties.HeronNewsProperties;
import org.dromara.heron.config.properties.HeronProductionProperties;
import org.dromara.heron.domain.creative.*;
import org.dromara.heron.domain.*;
import org.dromara.heron.domain.vo.MediaAssetSelectionVo;
import org.dromara.heron.domain.vo.ProductionArtifactVo;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.api.IProductionStageReporter;
import org.dromara.heron.video.media.VideoNarrationTiming;
import org.dromara.heron.api.contract.ProductionGate;
import org.dromara.heron.video.evidence.dataset.DatasetPlaceholders;
import org.dromara.heron.video.evidence.knowledge.KnowledgePack;
import org.dromara.heron.video.media.BgmCatalog;
import org.dromara.heron.video.media.CoverBrief;
import org.dromara.heron.video.media.VideoCover;
import org.dromara.heron.video.media.SoundCueMixer;
import org.dromara.heron.video.media.SubtitleBurn;
import org.dromara.heron.video.quality.RetentionCliff;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import org.dromara.heron.kernel.support.ProductionProcessService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.TreeMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.dromara.heron.video.pipeline.DeliveryFiles.*;
import static org.dromara.heron.video.pipeline.VideoCompositionStage.*;
import static org.dromara.heron.video.pipeline.VideoDirectorStage.withRepairNote;
import static org.dromara.heron.video.pipeline.ProductionGates.*;

/** 单条成片的交付编排：准备输入、配音、渲染、闸门、审稿与返工、产物落库。 */
@Slf4j
public final class VideoDeliveryOrchestrator {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ProductionArtifactService artifacts;
    private final ProductionProcessService processes;
    private final HeronProductionProperties properties;
    private final HeronNewsProperties newsProperties;
    private final IProductionStageReporter stages;
    private final ShotDirectorAgent shotDirector;
    private final DirectorRepairAgent repairAgent;
    private final TreatmentDirector treatmentDirector;
    private final BeatAnalysis beatAnalysis;
    private final VideoRenderStage renderStage;
    private final VideoAudioStage audioStage;
    private final VideoAssetStage assetStage;
    private final VideoDirectorExecutionStage directorExecutionStage;
    private final VideoQualityStage qualityStage;
    private final VideoRepairStage repairStage;

    public VideoDeliveryOrchestrator(ProductionArtifactService artifacts, ProductionProcessService processes,
                                    HeronProductionProperties properties, HeronNewsProperties newsProperties,
                                    IProductionStageReporter stages, ShotDirectorAgent shotDirector,
                                    DirectorRepairAgent repairAgent, TreatmentDirector treatmentDirector,
                                    BeatAnalysis beatAnalysis, VideoRenderStage renderStage, VideoAudioStage audioStage,
                                    VideoAssetStage assetStage, VideoDirectorExecutionStage directorExecutionStage,
                                    VideoQualityStage qualityStage, VideoRepairStage repairStage) {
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

    /** 从已冻结的创意方案取封面文案；没有钩子方案时退回整段 hook。 */
    static CoverBrief coverBrief(CreativeDirector.Plan plan) {
        if (plan == null) {
            return CoverBrief.empty();
        }
        CreativeBrief creative = plan.direction().creative().body();
        if (creative.hookPlan() == null) {
            return CoverBrief.from(creative.hook(), null, 1, "无 hookPlan，使用整段 hook");
        }
        return CoverBrief.from(creative.hookPlan().hookText(), creative.hookPlan().firstFramePromise(), 1,
            "运动量最大帧；三版布局内自动选中间版");
    }

    BgmCatalog.Pick pickBgm(JsonNode script, JsonNode input, ProductionRunVo run) {
        Path dir = BgmCatalog.directory();
        if (dir == null) {
            return new BgmCatalog.Pick(null, null, "配乐目录不存在，本期无配乐", new TreeMap<>());
        }
        BgmCatalog.Story story = BgmCatalog.storyOf(script, lineOf(input));
        return BgmCatalog.pick(BgmCatalog.load(dir), dir, story.line(), story.emotion(), story.rhythm(),
            run.inputJson());
    }

    static BgmCatalog.Pick lockCreativeMusic(Path work, BgmCatalog.Pick pick) {
        if (pick.file() == null || pick.track() == null) {
            throw new HeronBusinessException(409, "creative_music_missing", "选题没有可量测的曲库配乐");
        }
        try {
            // 子任务重试沿用同一工作目录；上次 attempt 已冻结过同名配乐时覆盖，而不是抛 FileAlreadyExistsException。
            Path locked = Files.copy(pick.file(), work.resolve("creative-bgm.mp3"), StandardCopyOption.REPLACE_EXISTING);
            return new BgmCatalog.Pick(pick.track(), locked, pick.reason(), pick.measured());
        } catch (IOException e) {
            throw new HeronBusinessException(503, "creative_music_unreadable", "创意配乐无法冻结：" + pick.track().key(), e);
        }
    }

    private void timeComposition(Path composition, List<VideoNarrationTiming.Span> timeline, double totalSeconds) {
        write(composition.resolve("index.html"),
            applyTimeline(read(composition.resolve("index.html")), timeline, totalSeconds));
    }

    static String lineOf(JsonNode input) {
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

    static String assetManifest(Path composition, JsonNode locked, List<MediaAssetSelectionVo> selections,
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
        // 镜头按需静态视觉资产（程序化信息图/知识卡等）的路径与 VisualProvenance 随清单落盘。
        var visualAssets = ShotVisualAssets.manifestEntries(composition);
        if (!visualAssets.isEmpty()) {
            manifest.put("visualAssets", visualAssets);
        }
        return JSON.writeValueAsString(manifest);
    }

    /** 分镜镜头窗，供画面信号闸把冻结段映射回镜头。 */
    static List<org.dromara.heron.video.quality.VideoSignalCheck.ShotWindow> shotWindows(
            CreativeDirector.Plan plan) {
        return plan.storyboard().body().shots().stream()
            .map(shot -> new org.dromara.heron.video.quality.VideoSignalCheck.ShotWindow(
                shot.shotId(), shot.startMs(), shot.endMs()))
            .toList();
    }

    static List<Map<String, Object>> fileHashes(Path composition) {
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

    ProductionResultVo deliver(ProductionRunVo run, VideoProductionPipeline.LaneInput lane, VideoProductionPipeline.ReviewOutcome review, JsonNode script,
                               VideoProductionPipeline.DataInput evidence, JsonNode trendDoc, String citations, KnowledgePack pack) {
        JsonNode input = lane.snapshot();
        boolean vibe = CreativeDirector.MODE.equals(input.path("creativeMode").asString(""));
        ReviewMode reviewMode = ReviewMode.parse(input.path("reviewMode").asString(""));
        JsonNode locked = input.path("assets");
        var profile = lane.profile();
        if (vibe && (profile == null || profile.landscape() || !"2d".equals(profile.mode())
            || treatmentDirector == null || !treatmentDirector.enabled() || beatAnalysis == null)) {
            throw new HeronBusinessException(503, "creative_engine_unavailable", "创意模式要求冻结的 9:16 Profile、导演模型与音乐分析");
        }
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
        Map<String, String> images = datasetLine || vibe ? Map.of()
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

        BgmCatalog.Pick bgmPick = pickBgm(renderScript, input, run);
        CreativeDirector.Plan creativePlan = null;
        CreativeDirector director = null;
        if (vibe) {
            stages.beginStage(run, "creative-plan", 13);
            director = treatmentDirector.creativeDirector();
            var direction = director.brief(run, CreativeTimeline.knowledge(renderScript, input, dataset, pack), null,
                directorExecutionStage.recipeCards());
            bgmPick = lockCreativeMusic(work, bgmPick);
            var track = bgmPick.track();
            var music = beatAnalysis.analyzeMusic(run, work, bgmPick.file(), track.key(),
                track.source().isBlank() ? "catalog:" + track.key() : track.source(),
                track.license().isBlank() ? "unverified" : track.license(),
                track.publishCleared() ? "preview+publish" : "preview-only", direction.creative().body().durationMs());
            creativePlan = director.plan(run, direction, music, sha256(bgmPick.file()), directorExecutionStage.recipeCards(),
                audioStage.creativeSoundAssets());
            write(work.resolve("creative-plan.json"), JSON.writeValueAsString(creativePlan));
        }

        // 已冻结的旧任务仍沿旧导演和旁白轴执行。
        TreatmentDirector.Treatment treatment = null;
        if (!vibe && profile != null && treatmentDirector != null && treatmentDirector.enabled()) {
            try {
                treatment = treatmentDirector.plan(run, JSON.writeValueAsString(renderScript),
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
        List<VideoNarrationTiming.Span> timeline;
        if (creativePlan != null) {
            stages.beginStage(run, "creative-timeline", 25);
            audioSeconds = creativePlan.music().body().durationMs() / 1000.0;
            var storyboard = creativePlan.storyboard().body();
            vtt = CreativeTimeline.vtt(storyboard);
            timeline = CreativeTimeline.spans(storyboard);
            boolean voiceRequired = creativePlan.direction().creative().body().voiceRequired();
            if (voiceRequired) {
                // 旁白是导演申请且写明理由的例外：走同一 TTS，按分镜字幕合成，不用稿件重新切段。
                stages.beginStage(run, "voice", 25);
                audioStage.speakLines(run, work, storyboard.shots().stream().map(ShotPlan::caption).toList(),
                    input.path("assets").path("voiceKey").asString(""));
                audioSeconds = renderStage.probeDuration(run, voice);
                gates.add(voiceGate(voice, audioSeconds));
            } else {
                renderStage.writeSilentAudio(run, work, voice, audioSeconds);
            }
            write(composition.resolve(SUBTITLES_FILE), vtt);
            gates.add(new ProductionGate("audio", "creative-plan.json#music", voiceRequired
                    ? "导演申请旁白并写明理由；TTS 实测音轨与配乐共同覆盖创意时间轴"
                    : "无旁白；量测同一首配乐覆盖创意时间轴",
                Map.of("audioMs", (long) storyboard.shots().getLast().endMs(), "voiceEnabled", voiceRequired)));
            gates.add(new ProductionGate("subtitles", SUBTITLES_FILE, "分镜字幕按已校验的连续镜头时间轴生成",
                Map.of("cues", storyboard.shots().size(), "coveredMs", storyboard.shots().getLast().endMs())));
        } else if (noNarration) {
            // 旧版无旁白模式：时间轴按脚本声明时长估算，字幕从脚本场景文本生成
            stages.beginStage(run, "voice", 25);
            audioSeconds = estimateScriptSeconds(renderScript);
            vtt = scriptToVtt(renderScript, audioSeconds);
            write(composition.resolve(SUBTITLES_FILE), vtt);
            // 空音轨：混音时 BGM 是唯一音源，不需要旁白文件
            renderStage.writeSilentAudio(run, work, voice, audioSeconds);
            timeline = VideoNarrationTiming.align(renderScript, JSON.readTree(subtitleJson(vtt)),
                Math.round(audioSeconds * 1000));
            log.info("无旁白模式：跳过 TTS，时间轴按脚本估算 {}s（versionId={}）", audioSeconds, run.versionId());
        } else {
            stages.beginStage(run, "voice", 25);
            audioStage.speak(run, work, renderScript, input.path("assets").path("voiceKey").asString(""));
            audioSeconds = renderStage.probeDuration(run, voice);
            gates.add(voiceGate(voice, audioSeconds));
            vtt = read(composition.resolve(SUBTITLES_FILE));
            timeline = VideoNarrationTiming.align(renderScript, JSON.readTree(subtitleJson(vtt)),
                Math.round(audioSeconds * 1000));
            gates.add(subtitleGate(composition.resolve(SUBTITLES_FILE), audioSeconds, timeline));
        }
        String subtitles = subtitleJson(vtt);
        SubtitleBurn.Prepared burnedSubtitles = vibe || newsProperties.getSubtitles().isBurn()
            ? SubtitleBurn.prepare(work, profile == null ? renderStage.profileDir(input) : composition, vtt) : null;

        stages.beginStage(run, "render", 45);
        JsonNode subtitleNodes = JSON.readTree(subtitles);
        SoundCueMixer.Result sound = vibe ? audioStage.renderCreativeSound(run, work, creativePlan.storyboard().body())
            : audioStage.renderSoundCues(run, work, timeline, subtitleNodes, renderScript);
        gates.addAll(sound.checks().stream().map(ProductionGates::soundCueGate).toList());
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
        CreativeScenes creativeScenes = vibe
            ? directorExecutionStage.creativeScenes(audioStage, false, reviewMode) : null;
        CreativeScenes.Result produced = null;
        if (vibe) {
            try {
                produced = creativeScenes.produce(run, work, composition, creativePlan, director, dataset, bgmPick.file(), sound.bed(), burnedSubtitles);
            } catch (IOException e) {
                throw new HeronBusinessException(503, "creative_scene_io", "创意镜头产物不可读写", e);
            }
        }
        List<DirectorPipeline.Shot> shots = List.of();
        if (!vibe && profile != null) {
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
        List<DirectorVisualRework.Sample> samples = vibe
            ? CreativeReview.filmSamples(creativePlan.storyboard().body().shots(), creativePlan.music().body().durationMs(), SHEET_TILES)
            : shots.isEmpty() ? List.of() : DirectorVisualRework.samples(shots, SHEET_TILES);
        if (profile == null) {
            timeComposition(composition, timeline, audioSeconds);
        } else if (!vibe) {
            DirectorPipeline.compose(composition, profile, renderScript, dataset, shots);
            if (shotDirector != null && shotDirector.enabled()) {
                directorExecutionStage.composeAgentShots(run, composition, profile, renderScript, dataset, shots, treatment, beats);
            }
        }
        long renderStartedAt = System.nanoTime();
        JsonNode check;
        if (vibe) {
            check = creativeScenes.renderCreative(run, work, COMPOSITION_DIR, RAW_FILE);
        } else {
            check = renderStage.checkComposition(run, work, COMPOSITION_DIR);
            renderStage.render(run, work, profile == null, COMPOSITION_DIR, RAW_FILE);
        }
        long renderMs = (System.nanoTime() - renderStartedAt) / 1_000_000L;
        gates.add(renderGate(work.resolve(RAW_FILE), renderMs, audioSeconds));
        int[] canvas = profile == null ? templateSize(templateDir) : new int[]{profile.width(), profile.height()};
        gates.add(decodeGate(renderStage.decode(run, work.resolve(RAW_FILE)), audioSeconds, canvas[0], canvas[1]));

        stages.beginStage(run, "finalize", 85);
        var audio = audioStage.mixAndTag(run, work, timeline.getLast(), sound.bed(), burnedSubtitles, bgmPick, vibe);
        gates.add(audio.gate());
        Path finalFile = audio.finalFile();
        if (burnedSubtitles != null) {
            gates.add(SubtitleBurn.verify(processes, run, work, RAW_FILE, FINAL_FILE, burnedSubtitles));
        }
        gates.add(renderStage.aigcMetadataGate(run, finalFile));
        Path sheet = renderStage.contactSheet(run, work, finalFile, work.resolve(SHEET_FILE), samples);
        gates.add(visualGate(check, sheet));
        gates.add(vibe ? renderStage.videoSignalGate(run, work, finalFile, shotWindows(creativePlan))
            : renderStage.videoSignalGate(run, work, finalFile));
        gates.add(aigcVisibleGate(check, composition));
        Artifact<QualityReport> creativeReview = null;
        List<Artifact<QualityReport>> creativeRepairs = List.of();
        JsonNode technicalReview = null;
        if (vibe) {
            var report = creativeScenes.finalReview(run, creativePlan, sheet, samples);
            var repairs = new java.util.ArrayList<Artifact<QualityReport>>();
            int repairRounds = 0;
            for (int round = 1; round <= CreativeScenes.GROUP_ROUNDS && report.verdict() == Verdict.REPAIR; round++) {
                stages.beginStage(run, "creative-repair", 82);
                CreativeScenes.RepairBatch batch;
                try {
                    batch = creativeScenes.repairGroups(run, work, composition, creativePlan, director, dataset, produced, finalFile, round, report);
                } catch (IOException e) {
                    throw new HeronBusinessException(503, "creative_scene_io", "无法保存镜头组返工产物", e);
                }
                repairRounds++;
                repairs.addAll(batch.reviews());
                if (batch.replaced() == 0) {
                    break;
                }
                creativeScenes.renderCreative(run, work, COMPOSITION_DIR, RAW_FILE);
                var again = audioStage.mixAndTag(run, work, timeline.getLast(), sound.bed(), burnedSubtitles, bgmPick, true);
                finalFile = again.finalFile();
                gates.add(again.gate());
                if (burnedSubtitles != null) {
                    gates.add(SubtitleBurn.verify(processes, run, work, RAW_FILE, FINAL_FILE, burnedSubtitles));
                }
                gates.add(renderStage.aigcMetadataGate(run, finalFile));
                sheet = renderStage.contactSheet(run, work, finalFile, work.resolve(SHEET_FILE), samples);
                gates.add(renderStage.videoSignalGate(run, work, finalFile, shotWindows(creativePlan)));
                report = creativeScenes.finalReview(run, creativePlan, sheet, samples);
            }
            if (reviewMode == ReviewMode.HUMAN_REVIEW) {
                if (report.verdict() != Verdict.HUMAN_REVIEW) {
                    throw new HeronBusinessException(409, "failed_quality",
                        "HUMAN_REVIEW 整片审片未得到待人工审片结论："
                            + report.findings().stream().map(QualityFinding::description).toList());
                }
                technicalReview = HumanReviewTechnicalCheck.check(run, work, finalFile, sheet, renderStage, gates,
                    canvas[0], canvas[1], audioSeconds, creativePlan.storyboard().body().shots().getLast().endMs());
                HumanReviewTechnicalCheck.requirePassed(technicalReview);
            } else if (report.verdict() != Verdict.PASS) {
                throw new HeronBusinessException(409, "failed_quality", "整片与镜头组返工后仍未通过："
                    + report.findings().stream().map(QualityFinding::description).toList());
            }
            creativeReview = CreativeContracts.freeze("QualityReport", report, sha256(finalFile),
                produced.scenes().stream().map(Artifact::id).toList());
            creativeRepairs = repairs;
            gates.add(CreativeBeatCheck.gate(processes, run, work, FINAL_FILE,
                CreativeTimeline.hardCuts(creativePlan.storyboard().body().shots()),
                creativePlan.music().body().barStartsMs()));
            if (reviewMode == ReviewMode.HUMAN_REVIEW) {
                gates.add(new ProductionGate("creative_qa", "creative.json#finalReview",
                    "HUMAN_REVIEW 确定性技术检查通过，成片待人工审片",
                    Map.of("shots", produced.scenes().size(),
                        "technicalChecks", technicalReview.path("checks").size(),
                        "technicalPassed", true, "humanReviewRequired", true, "visualReviewRan", false)));
            } else {
                gates.add(new ProductionGate("creative_qa", "creative.json#finalReview", "逐镜、开头及整片联系表审片通过",
                    Map.of("shots", produced.scenes().size(), "score", report.score(), "repairRounds", repairRounds)));
            }
        }
        VideoCover.Result cover = newsProperties.getCover().isEnabled()
            ? VideoCover.create(processes, run, work, finalFile, canvas[0], canvas[1], timeline.get(0), work,
                coverBrief(creativePlan)) : null;
        if (cover != null) {
            gates.add(cover.gate());
        }
        gates.sort((left, right) -> left.gate().compareTo(right.gate()));

        String checks = gateJson(gates);
        String qualityReport = vibe && reviewMode == ReviewMode.HUMAN_REVIEW
            ? HumanReviewTechnicalCheck.qualityReport(technicalReview, samples.size(), sheet.getFileName().toString())
            : qualityStage.qualityReport(run, script, dataset, checks, subtitles, sheet, profile);
        ObjectNode visualRework = null;
        if (!vibe && profile != null && qualityReport != null) {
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
        if (vibe) {
            var creative = JSON.createObjectNode();
            creative.put("schemaVersion", 1);
            creative.put("status", "CREATION_COMPLETE");
            creative.put("reviewMode", reviewMode.name());
            creative.put("mediaPublishEligible", bgmPick.track().publishCleared() && sound.bed() == null);
            creative.set("plan", JSON.valueToTree(creativePlan));
            creative.set("scenes", JSON.valueToTree(produced.scenes()));
            creative.set("reviews", JSON.valueToTree(produced.reviews()));
            creative.set("repairReviews", JSON.valueToTree(creativeRepairs));
            creative.set("finalReview", JSON.valueToTree(creativeReview));
            if (reviewMode == ReviewMode.HUMAN_REVIEW) {
                creative.set("technicalReview", technicalReview);
            }
            creative.set("sources", JSON.valueToTree(produced.sources()));
            files.add(artifacts.finalizeFile(run, "creative", write(work.resolve("creative.json"), creative.toString()), "application/json"));
            files.add(artifacts.finalizeFile(run, "opening_preview", produced.opening(), "video/mp4"));
        }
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
        JsonNode retentionCliff = RetentionCliff.analyze(processes, run, work, finalFile, audioSeconds, work);
        if (qualityReport != null) {
            ObjectNode report = (ObjectNode) JSON.readTree(qualityReport);
            if (retentionCliff != null) {
                report.set("retentionCliff", retentionCliff);
            }
            result.put("qualityReport", report);
        }
        String contentProfile = ContentProfileWriter.writeJson(review.hookType, script);
        if (vibe && creativePlan != null) {
            // 配乐与镜头数是创意模式独有的归因维度；没有它们只能归到「未记录」，学习闭环就断在这里。
            contentProfile = ContentProfileWriter.withCreative(contentProfile,
                bgmPick.track() == null ? null : bgmPick.track().key(), creativePlan.storyboard().body().shots().size());
        }
        if (contentProfile != null) {
            result.put("contentProfile", JSON.readTree(contentProfile));
        }
        return new ProductionResultVo(files, JSON.writeValueAsString(result));
    }
}
