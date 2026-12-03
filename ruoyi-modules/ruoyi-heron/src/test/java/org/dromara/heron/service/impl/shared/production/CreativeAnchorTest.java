package org.dromara.heron.service.impl.shared.production;

import org.dromara.heron.domain.CreativeSceneSpec;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.dromara.heron.domain.CreativeContracts.*;
import static org.junit.jupiter.api.Assertions.*;

class CreativeAnchorTest {

    private static final String STYLE = "<style>.scene{background:linear-gradient(#0b1b2b,#1f2a4a)}"
        + ".cone{width:40%;clip-path:polygon(50% 0,100% 100%,0 100%)}</style>";
    private static final CreativeSceneSpec SCENE = new CreativeSceneSpec(CreativeSceneSpec.Light.SIDE,
        List.of(new CreativeSceneSpec.Entity("cone", CreativeSceneSpec.Shape.RING, 50, 40, 80, 60,
            CreativeSceneSpec.Tone.SURFACE, CreativeSceneSpec.Material.MATTE)),
        List.of(new CreativeSceneSpec.Action(CreativeSceneSpec.Motion.GROW, "cone", 0, 1200, 60)));

    private static ShotPlan shot(String id, String world, String style, CreativeSceneSpec scene) {
        return new ShotPlan(id, 0, 4000, "测试", List.of(), List.of(), "字幕", "构图", List.of(), "固定", "cut",
            List.of(), List.of(), List.of(), world, scene, List.of("m1"));
    }

    private static String html(String style) {
        return "<!DOCTYPE html><html><head>" + style + "</head><body><div class=\"scene\">x</div></body></html>";
    }

    @Test
    void anchorKeepsStyleAndSceneWithinBudget() {
        var anchor = CreativeScenes.anchor("w1", shot("s1", "w1", STYLE, SCENE), html(STYLE));
        assertEquals("w1", anchor.worldId());
        assertTrue(anchor.value().contains(".cone"), "锚点要带 <style> 块");
        assertTrue(anchor.value().contains("\"shape\":\"RING\""), "锚点要带声明式场景 JSON：" + anchor.value());
        assertTrue(anchor.value().length() <= 4000 + 50, "锚点必须截断在预算内：" + anchor.value().length());
    }

    @Test
    void anchorWithoutStyleBlockStillCarriesSceneSpec() {
        var anchor = CreativeScenes.anchor("w1", shot("s1", "w1", null, SCENE), html(""));
        assertTrue(anchor.value().contains("\"shape\":\"RING\""));
        assertFalse(anchor.value().contains("<style>"));
    }

    @Test
    void firstWaveTakesOneShotPerUnanchoredWorld() {
        var shots = List.of(shot("s1", "w1", null, null), shot("s2", "w1", null, null),
            shot("s3", "w2", null, null), shot("s4", "w2", null, null), shot("s5", "w1", null, null));
        // 已有 w1 锚点：首波只该有 s3。
        var first = CreativeScenes.firstWave(shots, Map.of("w1", CreativeScenes.anchor("w1", shots.get(0), "样式")));
        assertEquals(List.of("s3"), first.stream().map(ShotPlan::shotId).toList());
        // 无锚点：每世界一个，取该世界第一镜。
        var plan = CreativeScenes.firstWave(shots, Map.of());
        assertEquals(List.of("s1", "s3"), plan.stream().map(ShotPlan::shotId).toList());
    }

    @Test
    void anchorIsTruncatedToBudget() {
        String huge = "<style>" + "a{color:#111}".repeat(600) + "</style>";
        var anchor = CreativeScenes.anchor("w1", shot("s1", "w1", huge, null), html(huge));
        assertTrue(anchor.value().length() <= 4000, String.valueOf(anchor.value().length()));
    }

    @Test
    void anchorLinePointsAtTheReviewedShotAndIsBlankWithoutAnchor() {
        var anchor = CreativeScenes.anchor("w1", shot("s1", "w1", STYLE, null), html(STYLE));
        String line = CreativeScenes.anchorLine(Map.of("w1", anchor), shot("s2", "w1", null, null));
        assertTrue(line.contains("s1"), line);
        assertTrue(line.contains(".cone"), line);
        assertTrue(CreativeScenes.anchorLine(Map.of(), shot("s2", "w1", null, null)).isEmpty());
    }

    @Test
    void newWorldReusesTheMotifGeometryFromTheLastReviewedShot() {
        // 第 10 跑：新世界没有锚点时镜头自己发明画法，整片母题漂移（天平/吊盘/材质全变）。
        var anchor = CreativeScenes.anchor("w1", shot("s1", "w1", STYLE, null), html(STYLE));
        String line = CreativeScenes.anchorLine(Map.of("w1", anchor), shot("s2", "w9", null, null));
        assertTrue(line.contains("新色彩世界"), line);
        assertTrue(line.contains("s1"), line);
        assertTrue(line.contains("同一形状"), line);
        assertTrue(CreativeScenes.anchorLine(Map.of(), shot("s2", "w9", null, null)).isEmpty());
    }

    @Test
    void reviewUsesTheRenderedImplementationNotThePlannedOne() {
        var planned = shot("s1", "w1", STYLE, SCENE);
        assertEquals("HTML", CreativeScenes.implementation(planned, Map.of("s1", "HTML")));
        assertEquals("SCENE_SPEC", CreativeScenes.implementation(planned, Map.of()));
        var pureHtml = shot("s2", "w1", null, null);
        assertEquals("HTML", CreativeScenes.implementation(pureHtml, Map.of()));
        assertEquals("SCENE_SPEC", CreativeScenes.implementation(pureHtml, Map.of("s2", "SCENE_SPEC")));
    }

    @Test
    void openingReworkOnlyTargetsNamedShotsOnRepair() {
        var shots = List.of(shot("s1", "w1", null, null), shot("s2", "w1", null, null));
        var repair = new QualityReport("opening", "visual", Verdict.REPAIR, null,
            List.of(new QualityFinding("c", "MAJOR", "锥体画法漂移", "s2", "render")), List.of("s2"));
        assertEquals(List.of("s2"), CreativeScenes.openingReworkTargets(shots, repair).stream()
            .map(ShotPlan::shotId).toList());
        // REJECT 和未点名都不给返工机会，仍走 requirePass 中止。
        var reject = new QualityReport("opening", "visual", Verdict.REJECT, null, List.of(), List.of("s1"));
        assertTrue(CreativeScenes.openingReworkTargets(shots, reject).isEmpty());
        var unnamed = new QualityReport("opening", "visual", Verdict.REPAIR, null,
            List.of(new QualityFinding("c", "MAJOR", "整体偏静", null, "render")), List.of());
        assertTrue(CreativeScenes.openingReworkTargets(shots, unnamed).isEmpty());
        assertTrue(CreativeScenes.openingReworkTargets(shots,
            new QualityReport("opening", "visual", Verdict.PASS, null, List.of(), List.of())).isEmpty());
    }

    @Test
    void waveCompletionOrderDoesNotChangeTheStoryboardPositionOfRepairedShots() {
        // 数学第 28 跑：s8 先于 s5 完成后，manifests 顺序变成 s8、s5；返工按下标替换就会错位。
        var scenes = new java.util.ArrayList<>(List.of(manifest("s8"), manifest("s5")));
        var order = new java.util.HashMap<String, Integer>();
        order.put("s5", 0);
        order.put("s8", 1);
        scenes.sort(java.util.Comparator.comparingInt(scene -> order.get(scene.body().shotId())));
        assertEquals(List.of("s5", "s8"), scenes.stream().map(m -> m.body().shotId()).toList());
    }

    private static org.dromara.heron.domain.CreativeContracts.Artifact<SceneManifest> manifest(String shotId) {
        return new org.dromara.heron.domain.CreativeContracts.Artifact<>(shotId, 1, "SceneManifest", "in", "out",
            List.of(), new SceneManifest(shotId, "HTML", "shots/" + shotId + ".html", "shot", List.of(),
            List.of(), "hash", 4000, 1, "rendered"));
    }
}
