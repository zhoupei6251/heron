package org.dromara.heron.video.pipeline;

import org.dromara.heron.video.director.AttentionContract;
import org.dromara.heron.video.director.ProfileRegistry;
import cn.hutool.crypto.digest.DigestUtil;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.CreativeContracts;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionArtifactVo;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.video.media.VideoNarrationTiming;
import org.dromara.heron.api.contract.ProductionGate;
import org.dromara.heron.video.evidence.dataset.DatasetPlaceholders;
import org.dromara.heron.video.evidence.knowledge.KnowledgePack;
import org.dromara.heron.video.media.BgmCatalog;
import org.dromara.heron.video.media.VideoCover;
import org.dromara.heron.video.media.SoundCue;
import org.dromara.heron.video.media.SoundCueMixer;
import org.dromara.heron.video.media.SubtitleBurn;
import org.dromara.heron.kernel.artifact.BoundAsset;
import org.dromara.heron.kernel.artifact.RunAssetResolver;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;

import static org.dromara.heron.domain.CreativeContracts.*;
import static org.dromara.heron.video.pipeline.DeliveryFiles.*;
import static org.dromara.heron.video.pipeline.VideoDeliveryOrchestrator.*;
import static org.dromara.heron.video.pipeline.ProductionGates.*;

/**
 * Vibe 产线的阶段执行器：把一条 Run 拆成 11 个可独立调度、可重试的节点。
 *
 * <p>阶段之间通过 {@code heron_run_task.output_snapshot} 里的状态 JSON 衔接；工作目录里的
 * {@code stage-state.json} 只是本地缓存，换机器/清目录后仍可由数据库恢复。大文件不进 state，只存路径与指纹。
 */
@Slf4j
public final class VibeStageOrchestrator {

    public static final String BRIEF = "brief.main";
    public static final String EVIDENCE = "evidence.check";
    public static final String DIRECTOR = "director.main";
    public static final String VISUAL = "visual.bible";
    public static final String STORYBOARD = "storyboard.main";
    public static final String OPENING_RENDER = "opening.render";
    public static final String OPENING_REVIEW = "opening.review";
    public static final String SCENE_RENDER = "scene.render";
    public static final String FINAL_RENDER = "final.render";
    public static final String FINAL_REVIEW = "final.review";
    public static final String FINALIZE = "finalize.main";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String STATE_FILE = "stage-state.json";
    private static final Set<String> VISUAL_ASSET_TYPES = Set.of("CHARACTER", "SCENE", "PROP", "STYLE");

    private final VideoProductionPipeline video;
    private final RunAssetResolver runAssets;

    VibeStageOrchestrator(VideoProductionPipeline video, RunAssetResolver runAssets) {
        this.video = video;
        this.runAssets = runAssets;
    }

    /** 执行一个阶段；非 finalize 节点返回轻量阶段结果，finalize 返回正式交付结果。 */
    ProductionResultVo execute(ProductionRunVo run, String nodeKey) {
        return execute(run, nodeKey, null);
    }

    /**
     * 执行一个阶段，并优先使用上游节点落库的状态。
     *
     * <p>{@code priorStateJson} 来自 {@code heron_run_task.output_snapshot}；为空时才回退到
     * 工作目录里的 {@code stage-state.json}。这样换机器、清目录或进程崩溃后仍能续跑。
     */
    ProductionResultVo execute(ProductionRunVo run, String nodeKey, String priorStateJson) {
        Path work = video.artifacts().prepareWorkDirectory(run);
        State state = load(work, priorStateJson);
        try {
            return switch (nodeKey) {
                case BRIEF -> brief(run, work, state);
                case EVIDENCE -> evidence(run, work, state);
                case DIRECTOR -> director(run, work, state);
                case VISUAL -> visual(run, work, state);
                case STORYBOARD -> storyboard(run, work, state);
                case OPENING_RENDER -> openingRender(run, work, state);
                case OPENING_REVIEW -> openingReview(run, work, state);
                case SCENE_RENDER -> sceneRender(run, work, state);
                case FINAL_RENDER -> finalRender(run, work, state);
                case FINAL_REVIEW -> finalReview(run, work, state);
                case FINALIZE -> finalize(run, work, state);
                default -> throw new HeronBusinessException(400, "run_task_unknown", "未知阶段节点：" + nodeKey);
            };
        } catch (IOException e) {
            throw new HeronBusinessException(503, "stage_io", "阶段 " + nodeKey + " 读写工作目录失败", e);
        }
    }

    // ---------- 阶段 1-2：写稿与证据 ----------

    private ProductionResultVo brief(ProductionRunVo run, Path work, State state) {
        ProductionBizType source = source(run, state);
        JsonNode input = stateInput(run);
        if (run.bizType() != ProductionBizType.vibe_video
            || !source.kind().equals(input.path("kind").asString(""))
            || !VideoProductionDomain.sourceTypeOf(source, input.path("evidence")).equals(input.path("sourceType").asString(""))
            || !CreativeDirector.MODE.equals(input.path("creativeMode").asString(""))) {
            throw new HeronBusinessException(409, "news_line_conflict", "统一产线缺少相符的冻结来源或创作协议");
        }
        var prepared = video.lanes().prepare(run, source);
        state.source = source.name();
        state.scriptJson = prepared.review().script;
        state.reviewRecord = prepared.review().record;
        state.hookType = prepared.review().hookType;
        state.dataset = prepared.data() == null ? null : prepared.data().dataset();
        state.fetchedArtifact = prepared.data() == null ? null : JSON.valueToTree(prepared.data().fetched().artifact());
        state.trend = prepared.trend();
        // Run 绑定资产在开拍前冻结；之后改绑定不会替换已在执行的版本。
        state.boundAssets = JSON.valueToTree(resolveAssets(run));
        save(work, state);
        log.info("阶段 brief.main 完成 runId={} source={}", run.taskId(), source);
        return stageResult(BRIEF, state);
    }

    private ProductionResultVo evidence(ProductionRunVo run, Path work, State state) {
        ProductionBizType source = source(run, state);
        var lane = video.beginStage(run, source);
        log.info("阶段 evidence.check 输入 runId={} source={} dataset={} trend={}",
            run.taskId(), source, state.dataset == null ? "null" : state.dataset.toString(),
            state.trend == null ? "null" : state.trend.toString());
        var review = new VideoProductionPipeline.ReviewOutcome();
        review.script = state.scriptJson;
        review.record = state.reviewRecord;
        review.hookType = state.hookType;
        var data = state.dataset == null ? null
            : new VideoProductionPipeline.DataInput(null, state.dataset, false, null);
        var validated = video.lanes().validate(run, new VideoLanePipelines.Prepared(source, lane, review, data, state.trend));
        state.scriptJson = JSON.writeValueAsString(validated.script());
        state.citations = validated.citations();
        state.gates = JSON.valueToTree(lane.gates());
        save(work, state);
        log.info("阶段 evidence.check 完成 runId={} gates={}", run.taskId(), lane.gates().size());
        return stageResult(EVIDENCE, state);
    }

    // ---------- 阶段 3-5：导演、视觉与分镜 ----------

    private ProductionResultVo director(ProductionRunVo run, Path work, State state) {
        var lane = video.beginStage(run, source(run, state));
        var profile = lane.profile();
        requireCreativeEngine(profile);
        JsonNode script = script(state);
        JsonNode renderScript = state.dataset == null ? script : DatasetPlaceholders.resolve(script, state.dataset, state.trend);
        state.renderScript = JSON.writeValueAsString(renderScript);
        Path composition = DirectorPipeline.prepare(work, profile);
        var choice = chooseBgm(work, assets(state),
            () -> video.orchestrator().pickBgm(renderScript, lane.snapshot(), run));
        var pick = choice.pick();
        var director = video.treatmentDirector().creativeDirector();
        KnowledgePack pack = "knowledge_explainer".equals(lane.snapshot().path("kind").asString(""))
            ? video.knowledgePack(lane.snapshot()) : null;
        var direction = director.brief(run, CreativeTimeline.knowledge(renderScript, lane.snapshot(), state.dataset, pack));
        var track = pick.track();
        var music = video.beatAnalysis().analyzeMusic(run, work, pick.file(), track.key(),
            track.source().isBlank() ? "catalog:" + track.key() : track.source(),
            track.license().isBlank() ? "unverified" : track.license(),
            pick.track().publishCleared() ? "preview+publish" : "preview-only",
            direction.creative().body().durationMs());
        state.direction = JSON.valueToTree(direction);
        state.music = JSON.valueToTree(director.music(run, direction, music, sha256(pick.file())));
        state.bgm = bgmJson(pick);
        List<ProductionGate> gates = gates(state);
        gates.add(new ProductionGate("assets", "assets#profileSha256", "Profile 与共用渲染资产均与冻结摘要一致",
            Map.of("profileVersion", profile.version(), "profileMatched", true)));
        gates.add(new ProductionGate("asset_binding", "heron_run_asset",
            "配乐与音色优先使用 Run 绑定版本；PINNED 不可用时直接拒绝",
            Map.of("boundAssets", assets(state).size(), "bgmBound", choice.bound())));
        state.gates = JSON.valueToTree(gates);
        save(work, state);
        log.info("阶段 director.main 完成 runId={} bgm={}", run.taskId(), track.key());
        return stageResult(DIRECTOR, state);
    }

    private ProductionResultVo visual(ProductionRunVo run, Path work, State state) {
        var director = video.treatmentDirector().creativeDirector();
        var direction = direction(state);
        var visual = director.visual(run, direction, video.directorExecutionStage().recipeCards(),
            visualAssets(state));
        state.visual = JSON.valueToTree(visual);
        save(work, state);
        log.info("阶段 visual.bible 完成 runId={}", run.taskId());
        return stageResult(VISUAL, state);
    }

    private ProductionResultVo storyboard(ProductionRunVo run, Path work, State state) {
        var director = video.treatmentDirector().creativeDirector();
        var direction = direction(state);
        var visual = artifact(state.visual, VisualBible.class);
        var music = artifact(state.music, MusicMap.class);
        var storyboard = director.storyboard(run, direction, visual, music,
            video.directorExecutionStage().recipeCards(), video.audioStage().creativeSoundAssets());
        state.storyboard = JSON.valueToTree(storyboard);
        save(work, state);
        log.info("阶段 storyboard.main 完成 runId={} shots={}", run.taskId(), storyboard.body().shots().size());
        return stageResult(STORYBOARD, state);
    }

    // ---------- 阶段 6-8：开场、审片与后段 ----------

    private ProductionResultVo openingRender(ProductionRunVo run, Path work, State state) throws IOException {
        var lane = video.beginStage(run, source(run, state));
        var plan = plan(state);
        var storyboard = plan.storyboard().body();
        Path composition = work.resolve(COMPOSITION_DIR);
        prepareAudio(run, work, composition, state, plan);
        var scenes = video.directorExecutionStage().creativeScenes(video.audioStage(), true);
        var opening = scenes.renderOpening(run, work, composition, plan,
            video.treatmentDirector().creativeDirector(), state.dataset, bgm(state).file(),
            soundBed(state), burned(state));
        state.openingScenes = JSON.valueToTree(opening.scenes());
        state.openingReviews = JSON.valueToTree(opening.reviews());
        state.openingAnchors = anchorsJson(opening.anchors());
        state.openingFile = opening.opening().toString();
        state.openingCandidate = candidateJson(opening.candidate());
        state.tokens = opening.tokens();
        state.reviewParseFailure = scenes.reviewParseFailure();
        save(work, state);
        log.info("阶段 opening.render 完成 runId={} preview={}", run.taskId(), opening.previewShots().size());
        return stageResult(OPENING_RENDER, state);
    }

    private ProductionResultVo openingReview(ProductionRunVo run, Path work, State state) throws IOException {
        var plan = plan(state);
        Path composition = work.resolve(COMPOSITION_DIR);
        var rendered = openingState(work, composition, state, plan);
        var scenes = video.directorExecutionStage().creativeScenes(video.audioStage(), true);
        scenes.restoreReviewParseFailure(state.reviewParseFailure);
        var reviewed = scenes.reviewOpeningStage(run, work, composition, plan,
            video.treatmentDirector().creativeDirector(), state.dataset, bgm(state).file(),
            soundBed(state), burned(state), rendered, false);
        state.openingScenes = JSON.valueToTree(reviewed.scenes());
        state.openingReviews = JSON.valueToTree(reviewed.reviews());
        state.openingAnchors = anchorsJson(reviewed.anchors());
        state.openingFile = reviewed.opening().toString();
        state.reviewParseFailure = scenes.reviewParseFailure();
        save(work, state);
        log.info("阶段 opening.review 完成 runId={} verdict={}", run.taskId(), latestOpeningVerdict(state));
        return stageResult(OPENING_REVIEW, state);
    }

    private ProductionResultVo sceneRender(ProductionRunVo run, Path work, State state) throws IOException {
        var plan = plan(state);
        Path composition = work.resolve(COMPOSITION_DIR);
        var scenes = video.directorExecutionStage().creativeScenes(video.audioStage(), true);
        scenes.restoreReviewParseFailure(state.reviewParseFailure);
        var opening = openingState(work, composition, state, plan);
        var produced = scenes.produceScenes(run, work, composition, plan,
            video.treatmentDirector().creativeDirector(), state.dataset, opening, false);
        long started = System.nanoTime();
        JsonNode check = scenes.renderCreative(run, work, COMPOSITION_DIR, RAW_FILE);
        state.renderMs = (System.nanoTime() - started) / 1_000_000L;
        state.scenes = JSON.valueToTree(produced.scenes());
        state.sceneReviews = JSON.valueToTree(produced.reviews());
        state.openingFile = produced.opening().toString();
        state.rawFile = work.resolve(RAW_FILE).toString();
        state.renderCheck = check;
        state.reviewParseFailure = scenes.reviewParseFailure();
        save(work, state);
        log.info("阶段 scene.render 完成 runId={} scenes={}", run.taskId(), produced.scenes().size());
        return stageResult(SCENE_RENDER, state);
    }

    // ---------- 阶段 9-11：成片、整片审片与交付 ----------

    private ProductionResultVo finalRender(ProductionRunVo run, Path work, State state) {
        var plan = plan(state);
        var profile = video.beginStage(run, source(run, state)).profile();
        Path composition = work.resolve(COMPOSITION_DIR);
        List<VideoNarrationTiming.Span> timeline = timeline(state);
        List<ProductionGate> gates = gates(state);
        gates.add(renderGate(Path.of(state.rawFile), state.renderMs == null ? 0 : state.renderMs, state.audioSeconds));
        gates.add(decodeGate(video.renderStage().decode(run, Path.of(state.rawFile)), state.audioSeconds,
            profile.width(), profile.height()));
        var audio = video.audioStage().mixAndTag(run, work, timeline.getLast(), soundBed(state),
            burned(state), bgm(state), true);
        gates.add(audio.gate());
        Path finalFile = audio.finalFile();
        var burned = burned(state);
        if (burned != null) {
            gates.add(SubtitleBurn.verify(video.processes(), run, work, RAW_FILE, FINAL_FILE, burned));
        }
        gates.add(video.renderStage().aigcMetadataGate(run, finalFile));
        var samples = CreativeReview.filmSamples(plan.storyboard().body().shots(),
            plan.music().body().durationMs(), SHEET_TILES);
        Path sheet = video.renderStage().contactSheet(run, work, finalFile, work.resolve(SHEET_FILE), samples);
        gates.add(visualGate(state.renderCheck, sheet));
        gates.add(video.renderStage().videoSignalGate(run, work, finalFile, shotWindows(plan)));
        gates.add(aigcVisibleGate(state.renderCheck, composition));
        state.finalFile = finalFile.toString();
        state.finalSheet = sheet.toString();
        state.samples = JSON.valueToTree(samples);
        state.gates = JSON.valueToTree(gates);
        save(work, state);
        log.info("阶段 final.render 完成 runId={} file={}", run.taskId(), finalFile.getFileName());
        return stageResult(FINAL_RENDER, state);
    }

    private ProductionResultVo finalReview(ProductionRunVo run, Path work, State state) {
        var plan = plan(state);
        Path composition = work.resolve(COMPOSITION_DIR);
        var scenes = video.directorExecutionStage().creativeScenes(video.audioStage(), true);
        scenes.restoreReviewParseFailure(state.reviewParseFailure);
        var samples = samples(state);
        List<ProductionGate> gates = gates(state);
        List<Artifact<QualityReport>> repairs = new ArrayList<>();
        var produced = produced(state, work, composition);
        Path finalFile = Path.of(state.finalFile);
        Path sheet = Path.of(state.finalSheet);
        var report = scenes.finalReview(run, plan, sheet, samples);
        int repairRounds = 0;
        for (int round = 1; round <= CreativeScenes.GROUP_ROUNDS && report.verdict() == Verdict.REPAIR; round++) {
            CreativeScenes.RepairBatch batch;
            try {
                batch = scenes.repairGroups(run, work, composition, plan,
                    video.treatmentDirector().creativeDirector(), state.dataset, produced,
                    finalFile, round, report);
            } catch (IOException e) {
                throw new HeronBusinessException(503, "creative_scene_io", "无法保存镜头组返工产物", e);
            }
            repairRounds++;
            repairs.addAll(batch.reviews());
            if (batch.replaced() == 0) {
                break;
            }
            scenes.renderCreative(run, work, COMPOSITION_DIR, RAW_FILE);
            var again = video.audioStage().mixAndTag(run, work, timeline(state).getLast(), soundBed(state),
                burned(state), bgm(state), true);
            finalFile = again.finalFile();
            gates.add(again.gate());
            var burned = burned(state);
            if (burned != null) {
                gates.add(SubtitleBurn.verify(video.processes(), run, work, RAW_FILE, FINAL_FILE, burned));
            }
            gates.add(video.renderStage().aigcMetadataGate(run, finalFile));
            sheet = video.renderStage().contactSheet(run, work, finalFile, work.resolve(SHEET_FILE), samples);
            gates.add(video.renderStage().videoSignalGate(run, work, finalFile, shotWindows(plan)));
            report = scenes.finalReview(run, plan, sheet, samples);
        }
        if (report.verdict() != Verdict.PASS) {
            throw new HeronBusinessException(409, "failed_quality", "整片与镜头组返工后仍未通过："
                + report.findings().stream().map(QualityFinding::description).toList());
        }
        var creativeReview = CreativeContracts.freeze("QualityReport", report, sha256(finalFile),
            produced.scenes().stream().map(Artifact::id).toList());
        gates.add(CreativeBeatCheck.gate(video.processes(), run, work, FINAL_FILE,
            CreativeTimeline.hardCuts(plan.storyboard().body().shots()),
            plan.music().body().barStartsMs()));
        gates.add(new ProductionGate("creative_qa", "creative.json#finalReview", "逐镜、开头及整片联系表审片通过",
            Map.of("shots", produced.scenes().size(), "score", report.score(),
                "repairRounds", repairRounds)));
        state.scenes = JSON.valueToTree(produced.scenes());
        state.sceneReviews = JSON.valueToTree(produced.reviews());
        state.finalFile = finalFile.toString();
        state.finalSheet = sheet.toString();
        state.finalReview = JSON.valueToTree(creativeReview);
        state.repairReviews = JSON.valueToTree(repairs);
        state.repairRounds = repairRounds;
        state.gates = JSON.valueToTree(gates);
        save(work, state);
        log.info("阶段 final.review 完成 runId={} score={} repairRounds={}", run.taskId(), report.score(), repairRounds);
        return stageResult(FINAL_REVIEW, state);
    }

    private ProductionResultVo finalize(ProductionRunVo run, Path work, State state) {
        var lane = video.beginStage(run, source(run, state));
        var profile = lane.profile();
        var plan = plan(state);
        Path composition = work.resolve(COMPOSITION_DIR);
        JsonNode script = script(state);
        JsonNode dataset = state.dataset;
        JsonNode trendDoc = state.trend;
        String subtitles = VideoCompositionStage.subtitleJson(state.vtt);
        Path finalFile = Path.of(state.finalFile);
        Path sheet = Path.of(state.finalSheet);
        List<ProductionGate> gates = gates(state);
        int[] canvas = new int[]{profile.width(), profile.height()};
        var samples = samples(state);
        VideoCover.Result cover = video.newsProperties().getCover().isEnabled()
            ? VideoCover.create(video.processes(), run, work, finalFile, canvas[0], canvas[1], timeline(state).getFirst())
            : null;
        if (cover != null) {
            // 封面硬门：三张图都生成不算通过，主文案必须与钩子/首镜同一主体。
            var hook = plan.direction().creative().body().hookPlan();
            var coverCheck = AttentionContract.check(hook, plan.storyboard().body().shots(), cover.brief());
            if (coverCheck.rejected()) {
                throw new HeronBusinessException(409, coverCheck.code(),
                    "封面文案与钩子/首镜主体不一致：" + String.join("；", coverCheck.reasons()));
            }
            gates.add(cover.gate());
        }
        gates.sort((left, right) -> left.gate().compareTo(right.gate()));
        String checks = gateJson(gates);
        String qualityReport = video.qualityStage().qualityReport(run, script, dataset, checks, subtitles, sheet, profile);
        String manifest = assetManifest(composition, lane.snapshot().path("assets"), List.of(), null);
        if (!samples.isEmpty()) {
            ObjectNode directorManifest = (ObjectNode) JSON.readTree(manifest);
            directorManifest.set("contactSheetSamples", JSON.valueToTree(samples));
            manifest = directorManifest.toString();
        }
        var produced = produced(state, work, composition);
        List<ProductionArtifactVo> files = new ArrayList<>(List.of(
            finalize(run, "mp4", finalFile, "video/mp4"),
            finalize(run, "contact_sheet", sheet, "image/png"),
            finalize(run, "script", write(work.resolve("script.json"), JSON.writeValueAsString(script)),
                "application/json"),
            finalize(run, "subtitles", write(work.resolve("subtitles.json"), subtitles), "application/json"),
            finalize(run, "checks", write(work.resolve("checks.json"), checks), "application/json"),
            finalize(run, "asset_manifest", write(work.resolve("asset-manifest.json"), manifest),
                "application/json")));
        var creative = JSON.createObjectNode();
        creative.put("schemaVersion", 1);
        creative.put("status", "CREATION_COMPLETE");
        creative.put("mediaPublishEligible", bgm(state).track().publishCleared() && soundBed(state) == null);
        creative.set("plan", JSON.valueToTree(plan));
        creative.set("scenes", JSON.valueToTree(produced.scenes()));
        creative.set("reviews", JSON.valueToTree(produced.reviews()));
        creative.set("repairReviews", state.repairReviews == null ? JSON.createArrayNode() : state.repairReviews);
        creative.set("finalReview", state.finalReview);
        creative.set("sources", JSON.valueToTree(produced.sources()));
        files.add(finalize(run, "creative", write(work.resolve("creative.json"), creative.toString()), "application/json"));
        files.add(finalize(run, "opening_preview", produced.opening(), "video/mp4"));
        if (cover != null) {
            ProductionArtifactVo coverArtifact = finalize(run, "cover", cover.cover(), "image/png");
            files.add(coverArtifact);
            files.add(finalize(run, "cover_thumb", cover.thumb(), "image/png"));
        }
        if (state.fetchedArtifact != null) {
            files.add(JSON.treeToValue(state.fetchedArtifact, ProductionArtifactVo.class));
        }
        if (trendDoc != null) {
            files.add(finalize(run, "trend", write(work.resolve("trend.json"), JSON.writeValueAsString(trendDoc)),
                "application/json"));
        }
        if (state.citations != null) {
            files.add(finalize(run, "citations", write(work.resolve("citations.json"), state.citations),
                "application/json"));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sourceVersionId", run.versionId());
        result.put("artifactManifestSha256", DigestUtil.sha256Hex(JSON.writeValueAsString(files)));
        if (cover != null) {
            ProductionArtifactVo coverArtifact = files.stream().filter(file -> "cover".equals(file.kind())).findFirst().orElseThrow();
            result.put("coverUrl", VideoDeliveryOrchestrator.coverUrl(run.bizId(), run.versionId(), coverArtifact.artifactId()));
        }
        if (burned(state) != null) {
            result.put("subtitlesBurned", true);
        }
        result.put("script", script);
        result.put("editorialReview", JSON.readTree(state.reviewRecord));
        if (dataset != null) {
            result.put("dataset", dataset);
        }
        if (trendDoc != null) {
            result.put("trend", trendDoc);
        }
        result.put("durationMs", (long) Math.round(state.audioSeconds * 1000));
        result.put("checks", JSON.readTree(checks));
        if (qualityReport != null) {
            result.put("qualityReport", JSON.readTree(qualityReport));
        }
        String contentProfile = ContentProfileWriter.writeJson(state.hookType, script);
        if (contentProfile != null) {
            contentProfile = ContentProfileWriter.withCreative(contentProfile,
                bgm(state).track() == null ? null : bgm(state).track().key(), plan.storyboard().body().shots().size());
            result.put("contentProfile", JSON.readTree(contentProfile));
        }
        state.qualityReport = qualityReport;
        state.manifest = manifest;
        save(work, state);
        log.info("阶段 finalize.main 完成 runId={} artifacts={}", run.taskId(), files.size());
        return new ProductionResultVo(files, JSON.writeValueAsString(result), JSON.writeValueAsString(state));
    }

    // ---------- 音频准备（开场前一次） ----------

    private void prepareAudio(ProductionRunVo run, Path work, Path composition, State state, CreativeDirector.Plan plan) {
        var storyboard = plan.storyboard().body();
        state.audioSeconds = plan.music().body().durationMs() / 1000.0;
        state.vtt = CreativeTimeline.vtt(storyboard);
        state.timeline = JSON.valueToTree(CreativeTimeline.spans(storyboard));
        boolean voiceRequired = plan.direction().creative().body().voiceRequired();
        state.voiceRequired = voiceRequired;
        Path voice = composition.resolve(VOICE_FILE);
        if (voiceRequired) {
            video.audioStage().speakLines(run, work,
                storyboard.shots().stream().map(CreativeContracts.ShotPlan::caption).toList(),
                voiceKey(run, state));
            state.audioSeconds = video.renderStage().probeDuration(run, voice);
        } else {
            video.renderStage().writeSilentAudio(run, work, voice, state.audioSeconds);
        }
        write(composition.resolve(SUBTITLES_FILE), state.vtt);
        var burned = SubtitleBurn.prepare(work, composition, state.vtt);
        state.burnedSubtitles = burnedJson(burned);
        var sound = video.audioStage().renderCreativeSound(run, work, storyboard);
        state.soundBed = sound.bed() == null ? null : sound.bed().toString();
        state.soundChecks = JSON.valueToTree(sound.checks());
        List<ProductionGate> gates = gates(state);
        if (voiceRequired) {
            gates.add(voiceGate(voice, state.audioSeconds));
        }
        gates.add(new ProductionGate("audio", "creative-plan.json#music", voiceRequired
                ? "导演申请旁白并写明理由；TTS 实测音轨与配乐共同覆盖创意时间轴"
                : "无旁白；量测同一首配乐覆盖创意时间轴",
            Map.of("audioMs", storyboard.shots().getLast().endMs(), "voiceEnabled", voiceRequired)));
        gates.add(new ProductionGate("subtitles", SUBTITLES_FILE, "分镜字幕按已校验的连续镜头时间轴生成",
            Map.of("cues", storyboard.shots().size(), "coveredMs", storyboard.shots().getLast().endMs())));
        gates.addAll(sound.checks().stream().map(ProductionGates::soundCueGate).toList());
        state.gates = JSON.valueToTree(gates);
        save(work, state);
    }

    // ---------- 状态与重建 ----------

    /** 阶段状态：只放可重建的 JSON 与小标量，大文件只存路径。 */
    public static final class State {
        public String source;
        public String scriptJson;
        public String reviewRecord;
        public String hookType;
        public JsonNode dataset;
        public JsonNode trend;
        public String citations;
        public JsonNode fetchedArtifact;
        public JsonNode gates;
        public String renderScript;
        public JsonNode direction;
        public JsonNode visual;
        public JsonNode music;
        public JsonNode storyboard;
        public JsonNode bgm;
        public JsonNode boundAssets;
        public String tokens;
        public String reviewParseFailure;
        public Double audioSeconds;
        public String vtt;
        public JsonNode timeline;
        public Boolean voiceRequired;
        public JsonNode soundChecks;
        public String soundBed;
        public JsonNode burnedSubtitles;
        public JsonNode openingScenes;
        public JsonNode openingReviews;
        public JsonNode openingAnchors;
        public String openingFile;
        public JsonNode openingCandidate;
        public JsonNode scenes;
        public JsonNode sceneReviews;
        public String rawFile;
        public Long renderMs;
        public JsonNode renderCheck;
        public String finalFile;
        public String finalSheet;
        public JsonNode samples;
        public JsonNode finalReview;
        public JsonNode repairReviews;
        public Integer repairRounds;
        public String qualityReport;
        public String manifest;

        /**
         * JSON 显式 null 反序列化成 {@link tools.jackson.databind.node.NullNode}，不是 Java null；
         * 阶段判断若只看 {@code != null} 会把新闻稿误判成数据线。读入时统一折回 null。
         */
        void normalize() {
            dataset = present(dataset);
            trend = present(trend);
            fetchedArtifact = present(fetchedArtifact);
            gates = present(gates);
            direction = present(direction);
            visual = present(visual);
            openingCandidate = present(openingCandidate);
            openingScenes = present(openingScenes);
            openingAnchors = present(openingAnchors);
            samples = present(samples);
            finalReview = present(finalReview);
            repairReviews = present(repairReviews);
            renderCheck = present(renderCheck);
        }

        private static JsonNode present(JsonNode value) {
            return value == null || value.isNull() || value.isMissingNode() ? null : value;
        }
    }

    private State load(Path work, String priorStateJson) {
        if (priorStateJson != null && !priorStateJson.isBlank()) {
            try {
                State state = JSON.readValue(priorStateJson, State.class);
                state.normalize();
                return state;
            } catch (RuntimeException e) {
                throw new HeronBusinessException(409, "stage_state_invalid", "上游阶段状态不可读", e);
            }
        }
        return load(work);
    }

    private State load(Path work) {
        Path file = work.resolve(STATE_FILE);
        if (!Files.isRegularFile(file)) {
            return new State();
        }
        try {
            State state = JSON.readValue(Files.readString(file, StandardCharsets.UTF_8), State.class);
            state.normalize();
            return state;
        } catch (IOException | RuntimeException e) {
            throw new HeronBusinessException(409, "stage_state_invalid", "阶段状态不可读：" + file, e);
        }
    }

    private void save(Path work, State state) {
        Path file = work.resolve(STATE_FILE);
        Path temp = work.resolve(STATE_FILE + ".tmp");
        write(temp, JSON.writeValueAsString(state));
        try {
            Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            try {
                Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException move) {
                throw new java.io.UncheckedIOException(move);
            }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private ProductionResultVo stageResult(String nodeKey, State state) {
        ObjectNode out = JSON.createObjectNode();
        out.put("node", nodeKey);
        out.put("status", "succeeded");
        if (state.audioSeconds != null) {
            out.put("durationMs", Math.round(state.audioSeconds * 1000));
        }
        if (state.openingFile != null) {
            out.put("opening", state.openingFile);
        }
        if (state.finalFile != null) {
            out.put("final", state.finalFile);
        }
        return new ProductionResultVo(List.of(), out.toString(), JSON.writeValueAsString(state));
    }

    private ProductionBizType source(ProductionRunVo run, State state) {
        return state.source == null ? ProductionBizType.fromKind(stateInput(run).path("kind").asString(""))
            : ProductionBizType.valueOf(state.source);
    }

    private JsonNode stateInput(ProductionRunVo run) {
        return JSON.readTree(run.inputJson());
    }

    private JsonNode script(State state) {
        return JSON.readTree(state.scriptJson);
    }

    private CreativeDirector.Direction direction(State state) {
        JsonNode node = state.direction;
        if (node == null || node.isNull()) {
            throw new HeronBusinessException(409, "stage_state_invalid", "阶段状态缺少叙事导演产物");
        }
        return new CreativeDirector.Direction(
            artifact(node.path("knowledge"), KnowledgeBrief.class),
            artifact(node.path("creative"), CreativeBrief.class));
    }

    private CreativeDirector.Plan plan(State state) {
        return new CreativeDirector.Plan(
            direction(state),
            artifact(state.visual, VisualBible.class),
            artifact(state.music, MusicMap.class),
            artifact(state.storyboard, Storyboard.class));
    }

    private BgmCatalog.Pick bgm(State state) {
        JsonNode node = state.bgm;
        var track = JSON.treeToValue(node.path("track"), BgmCatalog.Track.class);
        return new BgmCatalog.Pick(track, Path.of(node.path("file").asString()), node.path("reason").asString(),
            JSON.convertValue(node.path("measured"), Map.class));
    }

    private List<BoundAsset> resolveAssets(ProductionRunVo run) {
        return runAssets == null ? List.of() : runAssets.resolve(run.taskId());
    }

    static List<BoundAsset> assets(State state) {
        if (state.boundAssets == null || state.boundAssets.isNull()) {
            return List.of();
        }
        return List.of(JSON.treeToValue(state.boundAssets, BoundAsset[].class));
    }

    /** 绑定资产里同类型只取一个：PINNED 优先，其次 PREFERRED；AUTO 不进确定性资产链路。 */
    static BoundAsset pickAsset(List<BoundAsset> assets, String type) {
        BoundAsset preferred = null;
        for (BoundAsset asset : assets) {
            if (!type.equals(asset.assetType())) {
                continue;
            }
            if (asset.pinned()) {
                return asset;
            }
            if (preferred == null && asset.preferred()) {
                preferred = asset;
            }
        }
        return preferred;
    }

    /** 资产版本的可用本地文件：优先 manifest.file，其次 source；URL 与缺失文件都视为不可用。 */
    static Path usableFile(BoundAsset asset) {
        List<String> candidates = new ArrayList<>();
        if (asset.manifest() != null) {
            candidates.add(asset.manifest().path("file").asString(""));
        }
        candidates.add(asset.source() == null ? "" : asset.source());
        for (String candidate : candidates) {
            if (candidate == null || candidate.isBlank()) {
                continue;
            }
            try {
                Path path = Path.of(candidate);
                if (Files.isRegularFile(path)) {
                    return path;
                }
            } catch (RuntimeException ignored) {
                // 非路径形态（如 http URL）直接跳过
            }
        }
        return null;
    }

    /** PINNED 缺 voiceKey 直接拒；PREFERRED 缺则回落冻结输入里的默认音色。 */
    static String boundVoiceKey(List<BoundAsset> assets) {
        BoundAsset voice = pickAsset(assets, "VOICE");
        if (voice == null) {
            return null;
        }
        String key = voice.manifest() == null ? "" : voice.manifest().path("voiceKey").asString("");
        if (!key.isBlank()) {
            return key;
        }
        if (voice.pinned()) {
            throw new HeronBusinessException(409, "asset_pinned_missing",
                "PINNED 音色资产缺少 voiceKey：" + voice.code() + " v" + voice.versionNo());
        }
        return null;
    }

    private String voiceKey(ProductionRunVo run, State state) {
        String bound = boundVoiceKey(assets(state));
        return bound != null ? bound : stateInput(run).path("assets").path("voiceKey").asString("");
    }

    private JsonNode visualAssets(State state) {
        List<BoundAsset> bound = assets(state).stream()
            .filter(asset -> VISUAL_ASSET_TYPES.contains(asset.assetType())).toList();
        if (bound.isEmpty()) {
            return null;
        }
        var array = JSON.createArrayNode();
        for (BoundAsset asset : bound) {
            var node = array.addObject();
            node.put("type", asset.assetType());
            node.put("code", asset.code());
            node.put("name", asset.name());
            node.put("mode", asset.mode());
            if (asset.prompt() != null && !asset.prompt().isBlank()) {
                node.put("prompt", asset.prompt());
            }
            if (asset.compatibility() != null && !asset.compatibility().isBlank()) {
                node.put("compatibility", asset.compatibility());
            }
        }
        return array;
    }

    private record BgmChoice(BgmCatalog.Pick pick, boolean bound) { }

    /**
     * 配乐：绑定 BGM 为 PINNED/PREFERRED 且文件可用时接管曲库摇号；PINNED 不可用直接拒，
     * PREFERRED 不可用回落曲库并留日志。AUTO 仍走确定性摇号。
     */
    private BgmChoice chooseBgm(Path work, List<BoundAsset> bound, Supplier<BgmCatalog.Pick> catalog) {
        BoundAsset asset = pickAsset(bound, "BGM");
        Path file = asset == null ? null : usableFile(asset);
        if (asset == null || file == null) {
            if (asset != null && asset.pinned()) {
                throw new HeronBusinessException(409, "asset_pinned_missing",
                    "PINNED 配乐资产不可用：" + asset.code() + " v" + asset.versionNo()
                        + "（source=" + asset.source() + "）");
            }
            if (asset != null) {
                log.warn("PREFERRED 配乐资产不可用，回落曲库：{} v{}", asset.code(), asset.versionNo());
            }
            return new BgmChoice(lockCreativeMusic(work, catalog.get()), false);
        }
        String license = asset.license() == null || asset.license().isBlank() ? "unverified" : asset.license();
        String source = asset.source() == null || asset.source().isBlank() ? "asset:" + asset.code() : asset.source();
        String useScope = asset.manifest() == null ? "" : asset.manifest().path("useScope").asString("");
        if (useScope.isBlank()) {
            // 资产默认只放预览；清单明确写了 preview+publish 才允许发布。
            useScope = "preview-only";
        }
        var track = new BgmCatalog.Track(asset.code() + "@v" + asset.versionNo(), file.toString(), 100,
            Set.of(), Set.of(), Set.of(), source, license, useScope);
        var pick = new BgmCatalog.Pick(track, file,
            "绑定配乐资产 " + asset.code() + " v" + asset.versionNo() + "（" + asset.mode() + "）", Map.of());
        return new BgmChoice(lockCreativeMusic(work, pick), true);
    }

    private SubtitleBurn.Prepared burned(State state) {
        JsonNode node = state.burnedSubtitles;
        if (node == null || node.isNull()) {
            return null;
        }
        return new SubtitleBurn.Prepared(Path.of(node.path("file").asString()),
            JSON.treeToValue(node.path("style"), SubtitleBurn.Style.class),
            node.path("cues").asInt(), node.path("sampleAtMs").asLong());
    }

    private Path soundBed(State state) {
        return state.soundBed == null ? null : Path.of(state.soundBed);
    }

    private List<ProductionGate> gates(State state) {
        if (state.gates == null || state.gates.isNull()) {
            return new ArrayList<>();
        }
        return new ArrayList<>(List.of(JSON.treeToValue(state.gates, ProductionGate[].class)));
    }

    private List<VideoNarrationTiming.Span> timeline(State state) {
        return List.of(JSON.treeToValue(state.timeline, VideoNarrationTiming.Span[].class));
    }

    private List<DirectorVisualRework.Sample> samples(State state) {
        return state.samples == null ? List.of()
            : List.of(JSON.treeToValue(state.samples, DirectorVisualRework.Sample[].class));
    }

    private CreativeScenes.OpeningState openingState(Path work, Path composition, State state, CreativeDirector.Plan plan) {
        List<CreativeContracts.ShotPlan> shots = plan.storyboard().body().shots();
        List<CreativeContracts.ShotPlan> preview = shots.stream().filter(shot -> shot.startMs() < OPENING_MS).toList();
        List<CreativeContracts.ShotPlan> tail = shots.subList(preview.size(), shots.size());
        return new CreativeScenes.OpeningState(shots, preview, tail,
            sceneArtifacts(state.openingScenes, SceneManifest.class),
            sceneArtifacts(state.openingReviews, QualityReport.class),
            sources(composition, state.openingScenes), anchors(state.openingAnchors),
            Path.of(state.openingFile), candidate(state.openingCandidate), state.tokens, null);
    }

    private CreativeScenes.Result produced(State state, Path work, Path composition) {
        List<Artifact<SceneManifest>> scenes = sceneArtifacts(state.scenes, SceneManifest.class);
        List<Artifact<QualityReport>> reviews = sceneArtifacts(state.sceneReviews, QualityReport.class);
        return new CreativeScenes.Result(scenes, reviews, sources(composition, state.scenes),
            state.openingFile == null ? work.resolve("opening.mp4") : Path.of(state.openingFile));
    }

    private Map<String, String> sources(Path composition, JsonNode scenes) {
        Map<String, String> sources = new LinkedHashMap<>();
        if (scenes == null || !scenes.isArray()) {
            return sources;
        }
        for (JsonNode scene : scenes) {
            String shotId = scene.path("body").path("shotId").asString("");
            if (shotId.isBlank()) {
                continue;
            }
            Path html = composition.resolve("shots").resolve(shotId + ".html");
            try {
                sources.put(shotId, Files.isRegularFile(html) ? Files.readString(html, StandardCharsets.UTF_8) : "");
            } catch (IOException e) {
                sources.put(shotId, "");
            }
        }
        return sources;
    }

    private JsonNode anchorsJson(Map<String, CreativeScenes.Anchor> anchors) {
        ObjectNode node = JSON.createObjectNode();
        for (var entry : anchors.entrySet()) {
            ObjectNode value = node.putObject(entry.getKey());
            value.put("worldId", entry.getValue().worldId());
            value.put("shotId", entry.getValue().shotId());
            value.put("value", entry.getValue().value());
        }
        return node;
    }

    private Map<String, CreativeScenes.Anchor> anchors(JsonNode node) {
        Map<String, CreativeScenes.Anchor> anchors = new java.util.concurrent.ConcurrentHashMap<>();
        if (node == null || !node.isObject()) {
            return anchors;
        }
        node.properties().forEach(entry -> anchors.put(entry.getKey(), new CreativeScenes.Anchor(
            entry.getValue().path("worldId").asString(), entry.getValue().path("shotId").asString(),
            entry.getValue().path("value").asString())));
        return anchors;
    }

    private JsonNode candidateJson(CreativeScenes.OpeningCandidate candidate) {
        ObjectNode node = JSON.createObjectNode();
        node.put("opening", candidate.opening().toString());
        node.put("sheet", candidate.sheet().toString());
        node.put("columns", candidate.columns());
        node.put("rows", candidate.rows());
        node.put("tileWidth", candidate.tileWidth());
        node.set("check", candidate.check());
        return node;
    }

    private CreativeScenes.OpeningCandidate candidate(JsonNode node) {
        return new CreativeScenes.OpeningCandidate(Path.of(node.path("opening").asString()),
            Path.of(node.path("sheet").asString()), node.path("columns").asInt(), node.path("rows").asInt(),
            node.path("tileWidth").asInt(), node.path("check"));
    }

    private JsonNode bgmJson(BgmCatalog.Pick pick) {
        ObjectNode node = JSON.createObjectNode();
        node.set("track", JSON.valueToTree(pick.track()));
        node.put("file", pick.file() == null ? null : pick.file().toString());
        node.put("reason", pick.reason());
        node.set("measured", JSON.valueToTree(pick.measured()));
        return node;
    }

    private JsonNode burnedJson(SubtitleBurn.Prepared burned) {
        if (burned == null) {
            return null;
        }
        ObjectNode node = JSON.createObjectNode();
        node.put("file", burned.file().toString());
        node.set("style", JSON.valueToTree(burned.style()));
        node.put("cues", burned.cues());
        node.put("sampleAtMs", burned.sampleAtMs());
        return node;
    }

    private String latestOpeningVerdict(State state) {
        if (state.openingReviews == null || !state.openingReviews.isArray() || state.openingReviews.isEmpty()) {
            return "missing";
        }
        return state.openingReviews.get(state.openingReviews.size() - 1).path("body").path("verdict").asString("unknown");
    }

    private static <T> Artifact<T> artifact(JsonNode node, Class<T> bodyType) {
        if (node == null || node.isNull()) {
            throw new HeronBusinessException(409, "stage_state_invalid", "阶段状态缺少 " + bodyType.getSimpleName() + " 上游产物");
        }
        List<String> parents = new ArrayList<>();
        for (JsonNode parent : node.path("parentArtifactIds")) {
            parents.add(parent.asString());
        }
        return new Artifact<>(node.path("id").asString(), node.path("schemaVersion").asInt(),
            node.path("type").asString(), node.path("inputHash").asString(), node.path("outputHash").asString(),
            parents, JSON.treeToValue(node.path("body"), bodyType));
    }

    private static <T> List<Artifact<T>> sceneArtifacts(JsonNode array, Class<T> bodyType) {
        List<Artifact<T>> artifacts = new ArrayList<>();
        if (array == null || !array.isArray()) {
            return artifacts;
        }
        for (JsonNode node : array) {
            artifacts.add(artifact(node, bodyType));
        }
        return artifacts;
    }

    private void requireCreativeEngine(ProfileRegistry.Profile profile) {
        if (profile == null || profile.landscape() || !"2d".equals(profile.mode())
            || video.treatmentDirector() == null || !video.treatmentDirector().enabled() || video.beatAnalysis() == null) {
            throw new HeronBusinessException(503, "creative_engine_unavailable",
                "创意模式要求冻结的 9:16 Profile、导演模型与音乐分析");
        }
    }

    /** 阶段定稿保留源文件：finalize 节点失败重试时还要从稳定工作目录重新定稿。 */
    private ProductionArtifactVo finalize(ProductionRunVo run, String kind, Path file, String mediaType) {
        return video.artifacts().finalizeFile(run, kind, file, mediaType, true);
    }

    private static String sha256(Path file) {
        return ProductionGates.sha256(file);
    }

    private static Path write(Path file, String content) {
        try {
            return Files.writeString(file, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
