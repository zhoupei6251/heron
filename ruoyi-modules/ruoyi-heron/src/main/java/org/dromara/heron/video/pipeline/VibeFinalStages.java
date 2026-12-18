package org.dromara.heron.video.pipeline;

import cn.hutool.crypto.digest.DigestUtil;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.api.contract.ProductionGate;
import org.dromara.heron.domain.creative.CreativeContracts;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionArtifactVo;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.video.director.AttentionContract;
import org.dromara.heron.video.media.SubtitleBurn;
import org.dromara.heron.video.media.VideoCover;
import org.dromara.heron.video.media.VideoNarrationTiming;
import org.dromara.heron.video.pipeline.VibeStageOrchestrator.State;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.dromara.heron.domain.creative.Artifact;
import org.dromara.heron.domain.creative.QualityFinding;
import org.dromara.heron.domain.creative.QualityReport;
import org.dromara.heron.domain.creative.SceneManifest;
import org.dromara.heron.domain.creative.Verdict;
import static org.dromara.heron.video.pipeline.DeliveryFiles.COMPOSITION_DIR;
import static org.dromara.heron.video.pipeline.DeliveryFiles.FINAL_FILE;
import static org.dromara.heron.video.pipeline.DeliveryFiles.RAW_FILE;
import static org.dromara.heron.video.pipeline.DeliveryFiles.SHEET_FILE;
import static org.dromara.heron.video.pipeline.DeliveryFiles.SHEET_TILES;
import static org.dromara.heron.video.pipeline.ProductionGates.aigcVisibleGate;
import static org.dromara.heron.video.pipeline.ProductionGates.decodeGate;
import static org.dromara.heron.video.pipeline.ProductionGates.gateJson;
import static org.dromara.heron.video.pipeline.ProductionGates.renderGate;
import static org.dromara.heron.video.pipeline.ProductionGates.sha256;
import static org.dromara.heron.video.pipeline.ProductionGates.visualGate;
import static org.dromara.heron.video.pipeline.VibeStageOrchestrator.FINAL_RENDER;
import static org.dromara.heron.video.pipeline.VibeStageOrchestrator.FINAL_REVIEW;
import static org.dromara.heron.video.pipeline.VibeStageSnapshot.*;
import static org.dromara.heron.video.pipeline.VideoDeliveryOrchestrator.assetManifest;
import static org.dromara.heron.video.pipeline.VideoDeliveryOrchestrator.shotWindows;

/** 完成整片混音、客观检查、视觉审片与定点返工，定稿交付产物。 */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class VibeFinalStages {

    private final VideoProductionPipeline video;

    // ---------- 阶段 9-11：成片、整片审片与交付 ----------

    ProductionResultVo finalRender(ProductionRunVo run, Path work, State state) {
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
        var motion = video.renderStage().motionProfile(run, work, finalFile);
        gates.add(video.renderStage().videoSignalGate(run, work, finalFile, shotWindows(plan), motion));
        gates.add(aigcVisibleGate(state.renderCheck, composition));
        state.finalFile = finalFile.toString();
        state.finalSheet = sheet.toString();
        state.motionProfile = JSON.valueToTree(motion.toMap());
        state.samples = JSON.valueToTree(samples);
        state.gates = JSON.valueToTree(gates);
        save(work, state);
        log.info("阶段 final.render 完成 runId={} file={}", run.taskId(), finalFile.getFileName());
        return stageResult(FINAL_RENDER, state);
    }

    ProductionResultVo finalReview(ProductionRunVo run, Path work, State state) {
        var plan = plan(state);
        Path composition = work.resolve(COMPOSITION_DIR);
        ReviewMode mode = reviewMode(run);
        var scenes = video.directorExecutionStage().creativeScenes(video.audioStage(), true, mode);
        scenes.restoreReviewParseFailure(state.reviewParseFailure);
        var samples = samples(state);
        List<ProductionGate> gates = gates(state);
        List<Artifact<QualityReport>> repairs = new ArrayList<>();
        var produced = produced(state, work, composition);
        Path finalFile = Path.of(state.finalFile);
        Path sheet = Path.of(state.finalSheet);
        if (state.motionProfile == null) {
            state.motionProfile = JSON.valueToTree(video.renderStage().motionProfile(run, work, finalFile).toMap());
        }
        var report = scenes.finalReview(run, plan, sheet, samples, state.motionProfile);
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
            // 上一轮意见点名了镜内时刻（shotId@atSec）就补成联络表取样帧，并重算运动曲线：
            // 复审看到的是返工后的成片，不是上一版留下的曲线。
            samples = CreativeReview.withFindingTimes(samples, plan.storyboard().body().shots(), report,
                plan.music().body().durationMs());
            int columns = 3;
            int rows = Math.max(1, Math.ceilDiv(samples.size(), columns));
            sheet = video.renderStage().contactSheet(run, work, finalFile, work.resolve(SHEET_FILE), samples,
                columns, rows, 360);
            var motion = video.renderStage().motionProfile(run, work, finalFile);
            state.motionProfile = JSON.valueToTree(motion.toMap());
            gates.add(video.renderStage().videoSignalGate(run, work, finalFile, shotWindows(plan), motion));
            report = scenes.finalReview(run, plan, sheet, samples, state.motionProfile);
        }
        JsonNode technicalReview = null;
        if (mode == ReviewMode.HUMAN_REVIEW) {
            if (report.verdict() != Verdict.HUMAN_REVIEW) {
                throw new HeronBusinessException(409, "failed_quality", "HUMAN_REVIEW 整片审片未得到待人工审片结论："
                    + report.findings().stream().map(QualityFinding::description).toList());
            }
            var profile = video.beginStage(run, source(run, state)).profile();
            technicalReview = HumanReviewTechnicalCheck.check(run, work, finalFile, sheet, video.renderStage(), gates,
                profile.width(), profile.height(), state.audioSeconds == null ? 0 : state.audioSeconds,
                plan.storyboard().body().shots().getLast().endMs());
            HumanReviewTechnicalCheck.requirePassed(technicalReview);
            state.technicalReview = technicalReview;
        } else if (report.verdict() != Verdict.PASS) {
            throw new HeronBusinessException(409, "failed_quality", "整片与镜头组返工后仍未通过："
                + report.findings().stream().map(QualityFinding::description).toList());
        }
        var creativeReview = CreativeContracts.freeze("QualityReport", report, sha256(finalFile),
            produced.scenes().stream().map(Artifact::id).toList());
        gates.add(CreativeBeatCheck.gate(video.processes(), run, work, FINAL_FILE,
            CreativeTimeline.hardCuts(plan.storyboard().body().shots()),
            plan.music().body().barStartsMs()));
        if (mode == ReviewMode.HUMAN_REVIEW) {
            gates.add(new ProductionGate("creative_qa", "creative.json#finalReview",
                "HUMAN_REVIEW 确定性技术检查通过，成片待人工审片",
                Map.of("shots", produced.scenes().size(),
                    "technicalChecks", technicalReview.path("checks").size(),
                    "technicalPassed", true, "humanReviewRequired", true, "visualReviewRan", false)));
        } else {
            gates.add(new ProductionGate("creative_qa", "creative.json#finalReview", "逐镜、开头及整片联系表审片通过",
                Map.of("shots", produced.scenes().size(), "score", report.score(),
                    "repairRounds", repairRounds)));
        }
        state.scenes = JSON.valueToTree(produced.scenes());
        state.sceneReviews = JSON.valueToTree(produced.reviews());
        state.finalFile = finalFile.toString();
        state.finalSheet = sheet.toString();
        state.samples = JSON.valueToTree(samples);
        state.finalReview = JSON.valueToTree(creativeReview);
        state.repairReviews = JSON.valueToTree(repairs);
        state.repairRounds = repairRounds;
        state.gates = JSON.valueToTree(gates);
        save(work, state);
        log.info("阶段 final.review 完成 runId={} mode={} score={} repairRounds={} technicalPassed={}",
            run.taskId(), mode, report.score(), repairRounds,
            technicalReview != null && technicalReview.path("passed").asBoolean(false));
        return stageResult(FINAL_REVIEW, state);
    }

    ProductionResultVo finalize(ProductionRunVo run, Path work, State state) {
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
            ? VideoCover.create(video.processes(), run, work, finalFile, canvas[0], canvas[1], timeline(state).getFirst(),
                work, VideoDeliveryOrchestrator.coverBrief(plan))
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
        ReviewMode mode = reviewMode(run);
        String qualityReport = mode == ReviewMode.HUMAN_REVIEW
            ? HumanReviewTechnicalCheck.qualityReport(state.technicalReview, samples.size(), sheet.getFileName().toString())
            : video.qualityStage().qualityReport(run, script, dataset, checks, subtitles, sheet, profile);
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
        creative.put("reviewMode", mode.name());
        creative.put("mediaPublishEligible", bgm(state).track().publishCleared() && soundBed(state) == null);
        creative.set("plan", JSON.valueToTree(plan));
        creative.set("scenes", JSON.valueToTree(produced.scenes()));
        creative.set("reviews", JSON.valueToTree(produced.reviews()));
        creative.set("repairReviews", state.repairReviews == null ? JSON.createArrayNode() : state.repairReviews);
        creative.set("finalReview", state.finalReview);
        if (mode == ReviewMode.HUMAN_REVIEW) {
            // 人工审片报告与裁决一起冻结；状态仍是待审，不冒充视觉 PASS。
            creative.set("technicalReview", state.technicalReview == null ? JSON.createObjectNode() : state.technicalReview);
        }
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
        log.info("阶段 finalize.main 完成 runId={} mode={} artifacts={}", run.taskId(), mode, files.size());
        return new ProductionResultVo(files, JSON.writeValueAsString(result), JSON.writeValueAsString(state));
    }

    private List<DirectorVisualRework.Sample> samples(State state) {
        return state.samples == null ? List.of()
            : List.of(JSON.treeToValue(state.samples, DirectorVisualRework.Sample[].class));
    }

    private CreativeScenes.Result produced(State state, Path work, Path composition) {
        List<Artifact<SceneManifest>> scenes = sceneArtifacts(state.scenes, SceneManifest.class);
        List<Artifact<QualityReport>> reviews = sceneArtifacts(state.sceneReviews, QualityReport.class);
        return new CreativeScenes.Result(scenes, reviews, sources(composition, state.scenes),
            state.openingFile == null ? work.resolve("opening.mp4") : Path.of(state.openingFile));
    }

    /** 阶段定稿保留源文件：finalize 节点失败重试时还要从稳定工作目录重新定稿。 */
    private ProductionArtifactVo finalize(ProductionRunVo run, String kind, Path file, String mediaType) {
        return video.artifacts().finalizeFile(run, kind, file, mediaType, true);
    }
}
