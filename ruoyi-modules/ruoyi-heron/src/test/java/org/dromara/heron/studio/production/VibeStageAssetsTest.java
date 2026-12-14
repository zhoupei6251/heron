package org.dromara.heron.studio.production;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.kernel.artifact.BoundAsset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Run 绑定资产的纯判定：PINNED 优先、不可用即拒，AUTO 不接管确定性资产。 */
class VibeStageAssetsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void pinnedWinsOverPreferredAndAutoIsIgnored() {
        var assets = List.of(
            asset("CHARACTER", "a", "AUTO", null),
            asset("BGM", "pref", "PREFERRED", null),
            asset("BGM", "pinned", "PINNED", null));
        assertEquals("pinned", VibeStageOrchestrator.pickAsset(assets, "BGM").code());
        assertNull(VibeStageOrchestrator.pickAsset(assets, "VOICE"));
        assertNull(VibeStageOrchestrator.pickAsset(List.of(asset("BGM", "auto", "AUTO", null)), "BGM"));
    }

    @Test
    void usableFileAcceptsManifestOrSourceAndRejectsMissing(@TempDir Path dir) throws Exception {
        Path file = Files.writeString(dir.resolve("bgm.mp3"), "x");
        var byManifest = asset("BGM", "m", "PINNED", JSON.createObjectNode().put("file", file.toString()));
        var bySource = asset("BGM", "s", "PINNED", null, file.toString());
        var missing = asset("BGM", "x", "PINNED", null, "http://example.com/bgm.mp3");
        assertEquals(file, VibeStageOrchestrator.usableFile(byManifest));
        assertEquals(file, VibeStageOrchestrator.usableFile(bySource));
        assertNull(VibeStageOrchestrator.usableFile(missing));
    }

    @Test
    void voiceKeyComesFromManifestAndPinnedWithoutItFails() {
        var pinned = asset("VOICE", "v1", "PINNED", JSON.createObjectNode().put("voiceKey", "zh-CN-YunxiNeural"));
        assertEquals("zh-CN-YunxiNeural", VibeStageOrchestrator.boundVoiceKey(List.of(pinned)));

        var broken = asset("VOICE", "v2", "PINNED", null);
        var error = assertThrows(HeronBusinessException.class,
            () -> VibeStageOrchestrator.boundVoiceKey(List.of(broken)));
        assertEquals("asset_pinned_missing", error.getCode());

        assertNull(VibeStageOrchestrator.boundVoiceKey(List.of(asset("VOICE", "v3", "PREFERRED", null))));
    }

    @Test
    void boundAssetRoundTripsThroughJson() {
        var asset = asset("CHARACTER", "hero", "PINNED", JSON.createObjectNode().put("file", "/tmp/a.png"));
        var back = JSON.treeToValue(JSON.valueToTree(asset), BoundAsset.class);
        assertEquals("CHARACTER", back.assetType());
        assertEquals("hero", back.code());
        assertEquals("PINNED", back.mode());
        assertEquals("/tmp/a.png", back.manifest().path("file").asString());
    }

    private static BoundAsset asset(String type, String code, String mode, tools.jackson.databind.JsonNode manifest) {
        return asset(type, code, mode, manifest, null);
    }

    private static BoundAsset asset(String type, String code, String mode,
                                    tools.jackson.databind.JsonNode manifest, String source) {
        return new BoundAsset(type, code, code, mode, "general", 1, "prompt", source, "CC0", "9:16", manifest);
    }
}
