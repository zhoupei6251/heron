package org.dromara.heron.video.pipeline;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.api.contract.ProductionGate;
import org.dromara.heron.domain.creative.CreativeContracts;
import org.dromara.heron.domain.creative.ShotPlan;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.video.media.SubtitleBurn;
import org.dromara.heron.video.pipeline.VibeStageOrchestrator.State;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.dromara.heron.domain.creative.CreativeContracts.OPENING_MS;
import org.dromara.heron.domain.creative.QualityReport;
import org.dromara.heron.domain.creative.SceneManifest;
import static org.dromara.heron.video.pipeline.DeliveryFiles.COMPOSITION_DIR;
import static org.dromara.heron.video.pipeline.DeliveryFiles.RAW_FILE;
import static org.dromara.heron.video.pipeline.DeliveryFiles.SUBTITLES_FILE;
import static org.dromara.heron.video.pipeline.DeliveryFiles.VOICE_FILE;
import static org.dromara.heron.video.pipeline.ProductionGates.voiceGate;
import static org.dromara.heron.video.pipeline.VibePlanningStages.voiceKey;
import static org.dromara.heron.video.pipeline.VibeStageOrchestrator.OPENING_RENDER;
import static org.dromara.heron.video.pipeline.VibeStageOrchestrator.OPENING_REVIEW;
import static org.dromara.heron.video.pipeline.VibeStageOrchestrator.SCENE_RENDER;
import static org.dromara.heron.video.pipeline.VibeStageSnapshot.*;

/** 准备音轨与字幕，渲染开场试片，审片通过后制作后段并合成原片。 */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class VibeOpeningStages {

    private final VideoProductionPipeline video;

    // ---------- 阶段 6-8：开场、审片与后段 ----------

    ProductionResultVo openingRender(ProductionRunVo run, Path work, State state) throws IOException {
        var lane = video.beginStage(run, source(run, state));
        var plan = plan(state);
        var storyboard = plan.storyboard().body();
        Path composition = work.resolve(COMPOSITION_DIR);
        prepareAudio(run, work, composition, state, plan);
        var scenes = video.directorExecutionStage().creativeScenes(video.audioStage(), true, reviewMode(run));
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

    ProductionResultVo openingReview(ProductionRunVo run, Path work, State state) throws IOException {
        var plan = plan(state);
        Path composition = work.resolve(COMPOSITION_DIR);
        var rendered = openingState(work, composition, state, plan);
        var scenes = video.directorExecutionStage().creativeScenes(video.audioStage(), true, reviewMode(run));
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

    ProductionResultVo sceneRender(ProductionRunVo run, Path work, State state) throws IOException {
        var plan = plan(state);
        Path composition = work.resolve(COMPOSITION_DIR);
        var scenes = video.directorExecutionStage().creativeScenes(video.audioStage(), true, reviewMode(run));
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

    // ---------- 音频准备（开场前一次） ----------

    private void prepareAudio(ProductionRunVo run, Path work, Path composition, State state, CreativeDirector.Plan plan) {
        var storyboard = plan.storyboard().body();
        var voiceTrack = VibePlanningStages.voice(state);
        state.audioSeconds = plan.music().body().durationMs() / 1000.0;
        // 讲解模式的字幕跟着台词走：一条 cue 一句，语音结束即消失。
        state.vtt = CreativeTimeline.vtt(storyboard, voiceTrack);
        state.timeline = JSON.valueToTree(CreativeTimeline.spans(storyboard));
        boolean voiceRequired = plan.direction().creative().body().voiceRequired();
        state.voiceRequired = voiceRequired;
        Path voice = composition.resolve(VOICE_FILE);
        if (voiceTrack != null) {
            // 音轨已在导演阶段逐句合成并拼好；这里只按实测时长对账，不重复合成。
            state.audioSeconds = voiceTrack.durationMs() / 1000.0;
        } else if (voiceRequired) {
            video.audioStage().speakLines(run, work,
                storyboard.shots().stream().map(ShotPlan::caption).toList(),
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

    private CreativeScenes.OpeningState openingState(Path work, Path composition, State state, CreativeDirector.Plan plan) {
        List<ShotPlan> shots = plan.storyboard().body().shots();
        List<ShotPlan> preview = shots.stream().filter(shot -> shot.startMs() < OPENING_MS).toList();
        List<ShotPlan> tail = shots.subList(preview.size(), shots.size());
        return new CreativeScenes.OpeningState(shots, preview, tail,
            sceneArtifacts(state.openingScenes, SceneManifest.class),
            sceneArtifacts(state.openingReviews, QualityReport.class),
            sources(composition, state.openingScenes), anchors(state.openingAnchors),
            Path.of(state.openingFile), candidate(state.openingCandidate), state.tokens, null);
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
}
