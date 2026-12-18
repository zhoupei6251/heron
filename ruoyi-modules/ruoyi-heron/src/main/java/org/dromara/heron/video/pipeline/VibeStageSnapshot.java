package org.dromara.heron.video.pipeline;

import org.dromara.heron.api.contract.ProductionGate;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.video.media.BgmCatalog;
import org.dromara.heron.video.media.SubtitleBurn;
import org.dromara.heron.video.media.VideoNarrationTiming;
import org.dromara.heron.video.pipeline.VibeStageOrchestrator.State;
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

import org.dromara.heron.domain.creative.Artifact;
import org.dromara.heron.domain.creative.CreativeBrief;
import org.dromara.heron.domain.creative.KnowledgeBrief;
import org.dromara.heron.domain.creative.MusicMap;
import org.dromara.heron.domain.creative.Storyboard;
import org.dromara.heron.domain.creative.VisualBible;

/** 读写节点快照并还原上游契约，优先使用任务状态，工作目录只作本地缓存。 */
final class VibeStageSnapshot {

    static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String STATE_FILE = "stage-state.json";

    private VibeStageSnapshot() {
    }

    static State load(Path work, String priorStateJson) {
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

    private static State load(Path work) {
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

    static void save(Path work, State state) {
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

    static ProductionResultVo stageResult(String nodeKey, State state) {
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

    static ProductionBizType source(ProductionRunVo run, State state) {
        return state.source == null ? ProductionBizType.fromKind(stateInput(run).path("kind").asString(""))
            : ProductionBizType.valueOf(state.source);
    }

    static JsonNode stateInput(ProductionRunVo run) {
        return JSON.readTree(run.inputJson());
    }

    /** 冻结输入里的审片模式；旧 Run 未写 reviewMode 时按 AI_VISION 兼容。 */
    static ReviewMode reviewMode(ProductionRunVo run) {
        return ReviewMode.parse(stateInput(run).path("reviewMode").asString(""));
    }

    static JsonNode script(State state) {
        return JSON.readTree(state.scriptJson);
    }

    static CreativeDirector.Direction direction(State state) {
        JsonNode node = state.direction;
        if (node == null || node.isNull()) {
            throw new HeronBusinessException(409, "stage_state_invalid", "阶段状态缺少叙事导演产物");
        }
        return new CreativeDirector.Direction(
            artifact(node.path("knowledge"), KnowledgeBrief.class),
            artifact(node.path("creative"), CreativeBrief.class));
    }

    static CreativeDirector.Plan plan(State state) {
        return new CreativeDirector.Plan(
            direction(state),
            artifact(state.visual, VisualBible.class),
            artifact(state.music, MusicMap.class),
            artifact(state.storyboard, Storyboard.class));
    }

    static BgmCatalog.Pick bgm(State state) {
        JsonNode node = state.bgm;
        var track = JSON.treeToValue(node.path("track"), BgmCatalog.Track.class);
        return new BgmCatalog.Pick(track, Path.of(node.path("file").asString()), node.path("reason").asString(),
            JSON.convertValue(node.path("measured"), Map.class));
    }

    static SubtitleBurn.Prepared burned(State state) {
        JsonNode node = state.burnedSubtitles;
        if (node == null || node.isNull()) {
            return null;
        }
        return new SubtitleBurn.Prepared(Path.of(node.path("file").asString()),
            JSON.treeToValue(node.path("style"), SubtitleBurn.Style.class),
            node.path("cues").asInt(), node.path("sampleAtMs").asLong());
    }

    static Path soundBed(State state) {
        return state.soundBed == null ? null : Path.of(state.soundBed);
    }

    static List<ProductionGate> gates(State state) {
        if (state.gates == null || state.gates.isNull()) {
            return new ArrayList<>();
        }
        return new ArrayList<>(List.of(JSON.treeToValue(state.gates, ProductionGate[].class)));
    }

    static List<VideoNarrationTiming.Span> timeline(State state) {
        return List.of(JSON.treeToValue(state.timeline, VideoNarrationTiming.Span[].class));
    }

    static Map<String, String> sources(Path composition, JsonNode scenes) {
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

    static <T> Artifact<T> artifact(JsonNode node, Class<T> bodyType) {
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

    static <T> List<Artifact<T>> sceneArtifacts(JsonNode array, Class<T> bodyType) {
        List<Artifact<T>> artifacts = new ArrayList<>();
        if (array == null || !array.isArray()) {
            return artifacts;
        }
        for (JsonNode node : array) {
            artifacts.add(artifact(node, bodyType));
        }
        return artifacts;
    }

    static Path write(Path file, String content) {
        try {
            return Files.writeString(file, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
