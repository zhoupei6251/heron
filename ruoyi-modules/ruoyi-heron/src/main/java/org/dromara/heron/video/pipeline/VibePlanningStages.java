package org.dromara.heron.video.pipeline;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.api.contract.ProductionGate;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.artifact.BoundAsset;
import org.dromara.heron.kernel.artifact.RunAssetResolver;
import org.dromara.heron.video.director.ProfileRegistry;
import org.dromara.heron.video.evidence.dataset.DatasetPlaceholders;
import org.dromara.heron.video.evidence.knowledge.KnowledgePack;
import org.dromara.heron.video.media.BgmCatalog;
import org.dromara.heron.video.pipeline.VibeStageOrchestrator.State;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import org.dromara.heron.domain.creative.MusicMap;
import org.dromara.heron.domain.creative.NarrationMode;
import org.dromara.heron.domain.creative.VisualBible;
import org.dromara.heron.domain.creative.VoiceTrack;
import static org.dromara.heron.video.pipeline.ProductionGates.sha256;
import static org.dromara.heron.video.pipeline.VibeStageOrchestrator.BRIEF;
import static org.dromara.heron.video.pipeline.VibeStageOrchestrator.DIRECTOR;
import static org.dromara.heron.video.pipeline.VibeStageOrchestrator.EVIDENCE;
import static org.dromara.heron.video.pipeline.VibeStageOrchestrator.STORYBOARD;
import static org.dromara.heron.video.pipeline.VibeStageOrchestrator.VISUAL;
import static org.dromara.heron.video.pipeline.VibeStageSnapshot.*;
import static org.dromara.heron.video.pipeline.VideoDeliveryOrchestrator.lockCreativeMusic;

/** 冻结稿件与绑定资产，通过证据闸后生成导演、音乐、视觉和分镜契约。 */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class VibePlanningStages {

    private static final Set<String> VISUAL_ASSET_TYPES = Set.of("CHARACTER", "SCENE", "PROP", "STYLE");

    private final VideoProductionPipeline video;
    private final RunAssetResolver runAssets;

    // ---------- 阶段 1-2：写稿与证据 ----------

    ProductionResultVo brief(ProductionRunVo run, Path work, State state) {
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

    ProductionResultVo evidence(ProductionRunVo run, Path work, State state) {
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

    ProductionResultVo director(ProductionRunVo run, Path work, State state) {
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
        // 音轨方式：人工指定或配置锁定就照办；否则（auto）交给叙事模型按题材判断「讲出来」还是「看出来」。
        String requestedMode = NarrationMode.resolve(
            stateInput(run).path("productionBrief").path("expressionHints").path("narrationMode").asString(""),
            video.audioStage().defaultNarrationMode());
        var direction = director.brief(run,
            CreativeTimeline.knowledge(renderScript, lane.snapshot(), state.dataset, pack), requestedMode,
            video.directorExecutionStage().recipeCards());
        String narrationMode = NarrationMode.decide(requestedMode, direction.creative().body());
        state.narrationMode = narrationMode;
        log.info("音轨方式 runId={} requested={} resolved={} reason={}", run.taskId(), requestedMode, narrationMode,
            direction.creative().body().narrationReason());
        // 讲解模式先把台词与声音定下来：分镜要贴句切，配乐也按实测成片时长分析。
        if (NarrationMode.VOICEOVER.equals(narrationMode)) {
            var voiceover = new CreativeVoiceover(director, video.audioStage(),
                path -> video.renderStage().probeDuration(run, path))
                .prepare(run, work, direction, voiceKey(run, state));
            direction = voiceover.direction();
            state.voiceScript = JSON.valueToTree(voiceover.script());
            state.voiceTrack = JSON.valueToTree(voiceover.track());
        }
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
        // 音轨方式可追溯：是人定的、配置锁的，还是模型按题材选的，以及模型给的理由。
        String narrationReason = direction.creative().body().narrationReason();
        gates.add(new ProductionGate("narration_mode", "CreativeBrief#narrationReason",
            NarrationMode.AUTO.equals(requestedMode) ? "音轨方式由叙事模型按题材选择" : "音轨方式由制作单或配置锁定",
            Map.of("requested", requestedMode, "resolved", narrationMode,
                "reason", narrationReason == null ? "" : narrationReason)));
        state.gates = JSON.valueToTree(gates);
        save(work, state);
        log.info("阶段 director.main 完成 runId={} bgm={}", run.taskId(), track.key());
        return stageResult(DIRECTOR, state);
    }

    ProductionResultVo visual(ProductionRunVo run, Path work, State state) {
        var director = video.treatmentDirector().creativeDirector();
        var direction = direction(state);
        var visual = director.visual(run, direction, video.directorExecutionStage().recipeCards(),
            visualAssets(state));
        state.visual = JSON.valueToTree(visual);
        save(work, state);
        log.info("阶段 visual.bible 完成 runId={}", run.taskId());
        return stageResult(VISUAL, state);
    }

    ProductionResultVo storyboard(ProductionRunVo run, Path work, State state) {
        var director = video.treatmentDirector().creativeDirector();
        var direction = direction(state);
        var visual = artifact(state.visual, VisualBible.class);
        var music = artifact(state.music, MusicMap.class);
        var storyboard = director.storyboard(run, direction, visual, music,
            video.directorExecutionStage().recipeCards(), video.audioStage().creativeSoundAssets(), voice(state));
        state.storyboard = JSON.valueToTree(storyboard);
        save(work, state);
        log.info("阶段 storyboard.main 完成 runId={} shots={}", run.taskId(), storyboard.body().shots().size());
        return stageResult(STORYBOARD, state);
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

    /** 实测音轨；纯配乐或旧状态里没有时为 null。 */
    static VoiceTrack voice(State state) {
        return state.voiceTrack == null ? null : artifact(state.voiceTrack, VoiceTrack.class).body();
    }

    static String voiceKey(ProductionRunVo run, State state) {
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

    private JsonNode bgmJson(BgmCatalog.Pick pick) {
        ObjectNode node = JSON.createObjectNode();
        node.set("track", JSON.valueToTree(pick.track()));
        node.put("file", pick.file() == null ? null : pick.file().toString());
        node.put("reason", pick.reason());
        node.set("measured", JSON.valueToTree(pick.measured()));
        return node;
    }

    private void requireCreativeEngine(ProfileRegistry.Profile profile) {
        if (profile == null || profile.landscape() || !"2d".equals(profile.mode())
            || video.treatmentDirector() == null || !video.treatmentDirector().enabled() || video.beatAnalysis() == null) {
            throw new HeronBusinessException(503, "creative_engine_unavailable",
                "创意模式要求冻结的 9:16 Profile、导演模型与音乐分析");
        }
    }
}
