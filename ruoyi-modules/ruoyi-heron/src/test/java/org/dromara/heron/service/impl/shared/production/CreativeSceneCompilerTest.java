package org.dromara.heron.service.impl.shared.production;

import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.dromara.heron.domain.CreativeContracts.*;
import static org.dromara.heron.domain.CreativeSceneSpec.*;
import static org.junit.jupiter.api.Assertions.*;

class CreativeSceneCompilerTest {

    @Test
    void compilesTheFrozenActionAtItsShotLocalTime() {
        var shot = shot(new Action(Motion.REPLICATE, "seed", 0, 900, 70));
        var compiled = CreativeSceneCompiler.compile(shot);
        assertEquals(List.of("sphere", "replicate"), compiled.components());
        assertTrue(compiled.html().contains("\"startMs\":400"));
        assertEquals(compiled, CreativeSceneCompiler.compile(shot));
    }

    @Test
    void rejectsAnActionWithAnUnknownTargetOrOutsideTheShot() {
        assertThrows(HeronBusinessException.class,
            () -> CreativeSceneCompiler.compile(shot(new Action(Motion.GROW, "other", 0, 900, 50))));
        assertThrows(HeronBusinessException.class,
            () -> CreativeSceneCompiler.compile(shot(new Action(Motion.GROW, "seed", 0, 2800, 50))));
    }

    @Test
    void scenePlanningIsBestEffortAndSkipsBrokenDrafts() {
        var shot = shot(new Action(Motion.REPLICATE, "seed", 0, 900, 70));
        var valid = new CreativeDirector.SceneDraft(shot.shotId(), shot.scene());
        var bound = CreativeDirector.bindScenes(List.of(shot), new CreativeDirector.SceneDraft[]{valid}).get(shot.shotId());
        assertEquals(shot.shotId(), bound.shotId());
        assertNotNull(bound.scene());
        // 空批、重复、未知镜头都不再阻断整片：跳过即可，由镜头 Agent 兜底。
        assertTrue(CreativeDirector.bindScenes(List.of(shot), new CreativeDirector.SceneDraft[0]).isEmpty());
        assertEquals(1, CreativeDirector.bindScenes(List.of(shot), new CreativeDirector.SceneDraft[]{valid, valid}).size());
        assertTrue(CreativeDirector.bindScenes(List.of(shot),
            new CreativeDirector.SceneDraft[]{new CreativeDirector.SceneDraft("s9", shot.scene())}).isEmpty());
        assertThrows(HeronBusinessException.class,
            () -> CreativeSceneCompiler.compile(shot(new Action(Motion.FOLD, "seed", 0, 900, 70))));
    }

    @Test
    void normalizationFixesModelTypingWithoutLosingTheEvent() {
        var spec = new org.dromara.heron.domain.CreativeSceneSpec(
            org.dromara.heron.domain.CreativeSceneSpec.Light.SIDE,
            List.of(new Entity("probSlot", Shape.SPHERE, 120, -8, 260, 70, Tone.ACCENT, Material.GLASS)),
            List.of(new Action(Motion.REPLICATE, "probSlot", 0, 900, 140),
                new Action(Motion.GROW, "nottch", 0, 900, 50)));
        var shot = new ShotPlan("s1", 6000, 9000, "展示增长", List.of(), List.of(), "字幕", "构图",
            List.of(new VisualAction(6400, "球体复制", null)), "固定", "cut", List.of(), List.of(), List.of(), "w1", spec);
        var bound = CreativeDirector.bindScenes(List.of(shot),
            new CreativeDirector.SceneDraft[]{new CreativeDirector.SceneDraft("s1", spec)}).get("s1");
        assertNotNull(bound, "归一化后应可用");
        var scene = bound.scene();
        assertEquals("probslot", scene.entities().getFirst().id());
        assertEquals(80, scene.entities().getFirst().x(), "主体横向要收进中段");
        assertEquals(20, scene.entities().getFirst().y(), "主体中心要收进画面中段");
        assertEquals(140, scene.entities().getFirst().width());
        assertEquals(1, scene.actions().size(), "拼错目标的动作应丢弃，其余保留");
        assertEquals(100, scene.actions().getFirst().amount());
    }

    @Test
    void normalizationEnlargesTheActionTargetEvenWhenADecorationIsBigger() {
        var spec = new org.dromara.heron.domain.CreativeSceneSpec(
            org.dromara.heron.domain.CreativeSceneSpec.Light.TOP,
            List.of(new Entity("haze", Shape.PARTICLES, 50, 40, 95, 85, Tone.GLOW, Material.MATTE),
                new Entity("paper", Shape.PLANE, 50, 30, 40, 8, Tone.SURFACE, Material.PAPER)),
            List.of(new Action(Motion.FOLD, "paper", 0, 900, 70)));
        var normalized = spec.normalized();
        assertEquals(95, normalized.entities().get(0).width(), "装饰不该被放大");
        assertTrue(normalized.entities().get(1).width() >= 55, "动作指向的纸面才是主体");
        assertTrue(normalized.entities().get(1).height() >= 18, "主体不能是一根线");
    }

    @Test
    void normalizationEnlargesASubjectThatWouldFailTheOversightGate() {
        var spec = new org.dromara.heron.domain.CreativeSceneSpec(
            org.dromara.heron.domain.CreativeSceneSpec.Light.TOP,
            List.of(new Entity("paper-edge", org.dromara.heron.domain.CreativeSceneSpec.Shape.PLANE, 50, 55, 40, 8,
                org.dromara.heron.domain.CreativeSceneSpec.Tone.INK, org.dromara.heron.domain.CreativeSceneSpec.Material.PAPER)),
            List.of(new Action(Motion.FOLD, "paper-edge", 0, 900, 70)));
        var normalized = spec.normalized();
        var entity = normalized.entities().getFirst();
        assertTrue(entity.width() >= 55, "主体要占画面一半：" + entity.width());
        assertTrue(entity.height() >= 18, "细长主体要补足短边，否则只是一根线：" + entity.height());
        // 放大后仍能按原动作编译：纸片剖面的折叠是这一镜的知识点。
        assertNotNull(CreativeSceneCompiler.compile(shot(normalized)));
    }

    @Test
    void normalizationEnlargesAFoldedPaperSoTheCreaseIsCountable() {
        var thin = new org.dromara.heron.domain.CreativeSceneSpec(
            org.dromara.heron.domain.CreativeSceneSpec.Light.TOP,
            List.of(new Entity("paper", Shape.PLANE, 50, 30, 40, 8, Tone.SURFACE, Material.PAPER)),
            List.of(new Action(Motion.FOLD, "paper", 0, 900, 70)));
        var normalized = thin.normalized();
        var entity = normalized.entities().getFirst();
        assertTrue(Math.min(entity.width(), entity.height()) >= 26, "折起的纸面短边要 ≥26，翻面才有高度：" + entity);
        assertTrue(Math.max(entity.width(), entity.height()) >= 60, "折起的纸面长边要 ≥60，折痕和叠厚才排得开：" + entity);
        assertNotNull(CreativeSceneCompiler.compile(shot(normalized)));
    }

    @Test
    void aFoldedPaperWithAShortSideBelowTheMinimumFailsTheGate() {
        var thin = new org.dromara.heron.domain.CreativeSceneSpec(
            org.dromara.heron.domain.CreativeSceneSpec.Light.TOP,
            List.of(new Entity("paper", Shape.PLANE, 50, 30, 70, 20, Tone.SURFACE, Material.PAPER)),
            List.of(new Action(Motion.FOLD, "paper", 0, 900, 70)));
        var error = assertThrows(HeronBusinessException.class, () -> thin.validate(shot(thin)));
        assertTrue(error.getMessage().startsWith("SceneSpec.s1"), "错误串要指明镜头：" + error.getMessage());
    }

    @Test
    void fittingClampsAnOverlongActionInsteadOfDroppingTheScene() {
        var shot = shot(new Action(Motion.PUSH, "camera", 0, 5_000, 60));
        var fitted = shot.scene().fitted(shot);
        assertEquals(1, fitted.actions().size());
        assertEquals(2_600, fitted.actions().getFirst().durationMs(), "应裁到 6400ms 之后的剩余时长");
        assertNotNull(CreativeSceneCompiler.compile(shot(fitted)));
        // 起点已在镜尾之后的动作才丢弃。
        var late = new ShotPlan("s1", 6000, 9000, "测试", List.of(), List.of(), "字幕", "构图",
            List.of(new VisualAction(9_000, "已过镜尾", null)), "固定", "cut", List.of(), List.of(), List.of(), "w1",
            shot.scene());
        assertTrue(late.scene().fitted(late).actions().isEmpty());
    }

    @Test
    void scenePlanParsingToleratesExtraFieldsLowercaseEnumsAndNumericStrings() {
        String response = """
            ```json
            {"scenes":[{"shotId":"s1","note":"多余字段","scene":{"light":"top","extra":1,
            "entities":[{"id":"paper","shape":"plane","x":"50","y":40,"width":70,"height":12,
            "tone":"surface","material":"paper","glow":true}],
            "actions":[{"motion":"fold","target":"paper","event":0,"durationMs":"900","amount":80,"ease":"x"}]}}]}
            ```
            """;
        var drafts = CreativeDirector.parseScenes(response);
        assertEquals(1, drafts.length);
        assertEquals("s1", drafts[0].shotId());
        assertEquals(org.dromara.heron.domain.CreativeSceneSpec.Light.TOP, drafts[0].scene().light());
        var entity = drafts[0].scene().entities().getFirst();
        assertEquals(50, entity.x());
        assertEquals(70, entity.width());
        assertEquals(org.dromara.heron.domain.CreativeSceneSpec.Tone.SURFACE, entity.tone());
        assertEquals(Motion.FOLD, drafts[0].scene().actions().getFirst().motion());
        assertEquals(900, drafts[0].scene().actions().getFirst().durationMs());
    }

    private static ShotPlan shot(org.dromara.heron.domain.CreativeSceneSpec scene) {
        return new ShotPlan("s1", 6000, 9000, "展示增长", List.of(), List.of(), "字幕", "构图",
            List.of(new VisualAction(6400, "纸面折起", null)), "固定", "cut", List.of(), List.of(), List.of(), "w1", scene);
    }

    static ShotPlan shot(Action action) {
        return new ShotPlan("s1", 6000, 9000, "展示增长", List.of(), List.of(), "字幕", "构图",
            List.of(new VisualAction(6400, "球体复制", null)), "固定", "cut", List.of(), List.of(), List.of(), "w1",
            new org.dromara.heron.domain.CreativeSceneSpec(Light.SIDE,
                List.of(new Entity("seed", Shape.SPHERE, 50, 43, 60, 42, Tone.ACCENT, Material.GLASS)), List.of(action)));
    }
}
