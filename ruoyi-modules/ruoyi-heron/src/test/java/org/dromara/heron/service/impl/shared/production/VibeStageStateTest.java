package org.dromara.heron.service.impl.shared.production;

import org.dromara.heron.domain.CreativeContracts;
import org.dromara.heron.service.contract.ProductionGate;
import org.dromara.heron.service.impl.shared.media.BgmCatalog;
import org.dromara.heron.service.impl.shared.media.SubtitleBurn;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.dromara.heron.domain.CreativeContracts.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** 阶段状态必须能跨 Worker 重启从工作目录恢复。 */
class VibeStageStateTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void stateRoundTripsThroughJson() {
        var state = new VibeStageOrchestrator.State();
        state.source = "news_explainer";
        state.scriptJson = "{\"title\":\"t\"}";
        state.reviewRecord = "{\"verdict\":\"PASS\"}";
        state.hookType = "mystery";
        state.dataset = JSON.createObjectNode().put("facts", 1);
        state.gates = JSON.createArrayNode().add(JSON.createObjectNode().put("gate", "evidence"));
        state.direction = JSON.createObjectNode().put("type", "Direction");
        state.audioSeconds = 42.5;
        state.voiceRequired = false;
        state.timeline = JSON.createArrayNode().add(JSON.createObjectNode().put("id", "s1"));
        state.renderMs = 1234L;
        state.finalFile = "/tmp/final.mp4";
        state.boundAssets = JSON.createArrayNode().add(
            JSON.createObjectNode().put("assetType", "BGM").put("code", "bgm-1").put("mode", "PINNED"));

        String json = JSON.writeValueAsString(state);
        var restored = JSON.readValue(json, VibeStageOrchestrator.State.class);

        assertNotNull(restored);
        assertEquals("news_explainer", restored.source);
        assertEquals("mystery", restored.hookType);
        assertEquals(42.5, restored.audioSeconds);
        assertEquals(false, restored.voiceRequired);
        assertEquals(1234L, restored.renderMs);
        assertEquals("/tmp/final.mp4", restored.finalFile);
        assertEquals(1, restored.gates.size());
        assertEquals(1, restored.timeline.size());
        var bound = VibeStageOrchestrator.assets(restored);
        assertEquals(1, bound.size());
        assertEquals("bgm-1", bound.getFirst().code());
        assertEquals("PINNED", bound.getFirst().mode());
    }

    @Test
    void directorDirectionRoundTripsThroughJson() {
        var knowledge = new Artifact<KnowledgeBrief>("k1", 1, "KnowledgeBrief", "in", "out", List.of(),
            new KnowledgeBrief("t", "q", "thesis", List.of(), List.of(), List.of()));
        var creative = new Artifact<CreativeBrief>("c1", 1, "CreativeBrief", "in", "out", List.of("k1"),
            new CreativeBrief("hook", "mis", "rev", "strategy", "metaphor", "ending", 60000,
                List.of(new StoryBeat("b1", "p", "e")), null, "mystery", "vertical-60-90s"));
        var direction = new CreativeDirector.Direction(knowledge, creative);

        var node = JSON.valueToTree(direction);
        var back = new CreativeDirector.Direction(
            new Artifact<>(node.path("knowledge").path("id").asString(), 1, "KnowledgeBrief", "in", "out", List.of(),
                JSON.treeToValue(node.path("knowledge").path("body"), CreativeContracts.KnowledgeBrief.class)),
            new Artifact<>(node.path("creative").path("id").asString(), 1, "CreativeBrief", "in", "out", List.of("k1"),
                JSON.treeToValue(node.path("creative").path("body"), CreativeContracts.CreativeBrief.class)));

        assertEquals("k1", back.knowledge().id());
        assertEquals("mystery", back.creative().body().storyGrammarId());
    }

    @Test
    void gatesBgmAndBurnedSubtitlesRoundTrip() {
        var gates = List.of(new ProductionGate("evidence", "script", "通过", Map.of("facts", 2)));
        var gatesBack = JSON.treeToValue(JSON.valueToTree(gates), ProductionGate[].class);
        assertEquals("evidence", gatesBack[0].gate());
        assertEquals(2, gatesBack[0].measured().get("facts"));

        var track = new BgmCatalog.Track("bgm-1", "bgm.mp3", 10, Set.of("news"), Set.of("calm"),
            Set.of("steady"), "catalog", "CC0", "preview+publish");
        var bgm = JSON.createObjectNode();
        bgm.set("track", JSON.valueToTree(track));
        bgm.put("file", "/tmp/bgm.mp3");
        bgm.put("reason", "匹配");
        bgm.set("measured", JSON.createObjectNode().put("weight", 10));
        var trackBack = JSON.treeToValue(bgm.path("track"), BgmCatalog.Track.class);
        assertEquals("bgm-1", trackBack.key());
        assertEquals(Set.of("news"), trackBack.lines());

        var style = new SubtitleBurn.Style(1080, 1920, 48, 120, "Noto Sans SC",
            "&H00FFFFFF", "&H00000000", "&H80000000", 40);
        var styleBack = JSON.treeToValue(JSON.valueToTree(style), SubtitleBurn.Style.class);
        assertEquals(1080, styleBack.width());
        assertEquals("Noto Sans SC", styleBack.font());
        assertNotNull(Path.of("/tmp/subs.ass"));
    }
}
