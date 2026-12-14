package org.dromara.heron.studio.production;

import org.dromara.heron.domain.CreativeSceneSpec;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.dromara.heron.domain.CreativeContracts.ShotPlan;
import static org.dromara.heron.domain.CreativeContracts.VisualAction;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 三维组件的准入规则：投影维度是硬门控，三维镜只能有一个组件，且不得混排平面实体。
 * 这些规则不依赖 profile——编译期拿不到 profile，门控只能落在 {@code validate}。
 */
class CreativeSceneSpecTest {

    private static ShotPlan shot(CreativeSceneSpec scene) {
        // event 是 ShotPlan.actions 的零基下标，所以计划里必须真有一条动作，否则 0 越界。
        return new ShotPlan("s1", 0, 4000, "测试", List.of(), List.of(), "字幕", "构图",
            List.of(new VisualAction(600, "变化", null)), "固定", "cut",
            List.of(), List.of(), List.of(), "w1", scene, List.of("m1"));
    }

    private static CreativeSceneSpec.Entity globe(String id) {
        return new CreativeSceneSpec.Entity(id, CreativeSceneSpec.Shape.GLOBE, 50, 46, 70, 70,
            CreativeSceneSpec.Tone.INK, CreativeSceneSpec.Material.MATTE, null, null, null,
            new CreativeSceneSpec.Globe(List.of(new CreativeSceneSpec.GlobePoint(31, 121, 90))), null, null);
    }

    private static CreativeSceneSpec.Entity axis(String id, int count) {
        var values = new java.util.ArrayList<Integer>();
        for (int i = 0; i < count; i++) {
            values.add(40 + i);
        }
        return new CreativeSceneSpec.Entity(id, CreativeSceneSpec.Shape.AXIS_3D, 50, 52, 70, 55,
            CreativeSceneSpec.Tone.INK, CreativeSceneSpec.Material.MATTE, null, null, null, null,
            new CreativeSceneSpec.Axis(values, 100), null);
    }

    private static CreativeSceneSpec.Entity layer(String id, int count) {
        var weights = new java.util.ArrayList<Integer>();
        for (int i = 0; i < count; i++) {
            weights.add(10 + i);
        }
        return new CreativeSceneSpec.Entity(id, CreativeSceneSpec.Shape.LAYER_3D, 50, 52, 65, 55,
            CreativeSceneSpec.Tone.INK, CreativeSceneSpec.Material.MATTE, null, null, null, null, null,
            new CreativeSceneSpec.Layer(weights));
    }

    private static CreativeSceneSpec scene(String depth, List<CreativeSceneSpec.Entity> entities,
                                           CreativeSceneSpec.Motion motion, String target) {
        return new CreativeSceneSpec(CreativeSceneSpec.Light.SIDE, entities,
            List.of(new CreativeSceneSpec.Action(motion, target, 0, 1200, 80)), depth);
    }

    private static ShotPlan shot(CreativeSceneSpec scene, String role) {
        return new ShotPlan("s1", 0, 4000, "测试", List.of(), List.of(), "字幕", "构图",
            List.of(new VisualAction(600, "变化", null, role)), "固定", "cut",
            List.of(), List.of(), List.of(), "w1", scene, List.of("m1"));
    }

    @Test
    void rhythmRoleMustComeFromTheTemplateVocabulary() {
        var scene = scene("3d", List.of(globe("globe")), CreativeSceneSpec.Motion.SPIN, "globe");
        // 模板词汇原样通过；null 是旧产物的合法状态。
        assertDoesNotThrow(() -> scene.validate(shot(scene, "build")));
        assertDoesNotThrow(() -> scene.validate(shot(scene, null)));
        // 自造的角色名必须在契约层被拒，否则「按模板算时刻」会退化成各自发明一套。
        assertThrows(HeronBusinessException.class, () -> scene.validate(shot(scene, "climax")));
    }

    @Test
    void threeDimensionalShotAcceptsOneSpatialComponent() {
        var globeScene = scene("3d", List.of(globe("globe")), CreativeSceneSpec.Motion.SPIN, "globe");
        assertDoesNotThrow(() -> globeScene.validate(shot(globeScene)));
        var axisScene = scene("3d", List.of(axis("bars", 6)), CreativeSceneSpec.Motion.EXTEND, "bars");
        assertDoesNotThrow(() -> axisScene.validate(shot(axisScene)));
        var layerScene = scene("3d", List.of(layer("stack", 4)), CreativeSceneSpec.Motion.EXPLODE, "stack");
        assertDoesNotThrow(() -> layerScene.validate(shot(layerScene)));
    }

    @Test
    void twoDimensionalShotRejectsSpatialComponents() {
        var flat = scene("2d", List.of(globe("globe")), CreativeSceneSpec.Motion.SPIN, "globe");
        assertThrows(HeronBusinessException.class, () -> flat.validate(shot(flat)));
    }

    @Test
    void threeDimensionalShotRejectsMixingFlatEntities() {
        var plane = new CreativeSceneSpec.Entity("card", CreativeSceneSpec.Shape.PLANE, 50, 40, 60, 40,
            CreativeSceneSpec.Tone.SURFACE, CreativeSceneSpec.Material.PAPER);
        var mixed = scene("3d", List.of(globe("globe"), plane), CreativeSceneSpec.Motion.SPIN, "globe");
        assertThrows(HeronBusinessException.class, () -> mixed.validate(shot(mixed)));
    }

    @Test
    void bigBackdropDoesNotStandInForSmallActedSubject() {
        // 第 12 轮声明式首镜：底板铺满、真正在变的物件很小，审片判主体过小；契约应在渲染前拦下。
        var backdrop = new CreativeSceneSpec.Entity("desk", CreativeSceneSpec.Shape.PLANE, 50, 30, 90, 40,
            CreativeSceneSpec.Tone.SURFACE, CreativeSceneSpec.Material.PAPER);
        var token = new CreativeSceneSpec.Entity("token", CreativeSceneSpec.Shape.SPHERE, 50, 60, 12, 12,
            CreativeSceneSpec.Tone.ACCENT, CreativeSceneSpec.Material.MATTE);
        var small = new CreativeSceneSpec(CreativeSceneSpec.Light.SIDE, List.of(backdrop, token),
            List.of(new CreativeSceneSpec.Action(CreativeSceneSpec.Motion.SHIFT_Y, "token", 0, 1200, 40)));
        var error = assertThrows(HeronBusinessException.class, () -> small.validate(shot(small)));
        assertTrue(error.getMessage().contains("缺少大主体"), error.getMessage());

        var acted = new CreativeSceneSpec(CreativeSceneSpec.Light.SIDE, List.of(backdrop, token),
            List.of(new CreativeSceneSpec.Action(CreativeSceneSpec.Motion.SHIFT_X, "desk", 0, 1200, 40)));
        assertDoesNotThrow(() -> acted.validate(shot(acted)));
    }

    @Test
    void barFieldRejectsMoreThanTwentyFourColumns() {
        var tooMany = scene("3d", List.of(axis("bars", 25)), CreativeSceneSpec.Motion.EXTEND, "bars");
        assertThrows(HeronBusinessException.class, () -> tooMany.validate(shot(tooMany)));
    }

    @Test
    void layerStackRejectsMoreThanEightLayers() {
        var tooMany = scene("3d", List.of(layer("stack", 9)), CreativeSceneSpec.Motion.EXPLODE, "stack");
        assertThrows(HeronBusinessException.class, () -> tooMany.validate(shot(tooMany)));
    }

    @Test
    void spatialComponentsRejectForeignParameters() {
        // 天平参数挂在球面上：只有对应组件能持有专属参数。
        var wrong = new CreativeSceneSpec.Entity("globe", CreativeSceneSpec.Shape.GLOBE, 50, 46, 70, 70,
            CreativeSceneSpec.Tone.INK, CreativeSceneSpec.Material.MATTE,
            new CreativeSceneSpec.Balance(false, false, 0), null, null, null, null, null);
        var scene = scene("3d", List.of(wrong), CreativeSceneSpec.Motion.SPIN, "globe");
        assertThrows(HeronBusinessException.class, () -> scene.validate(shot(scene)));
    }

    @Test
    void spatialComponentsRejectGenericMotions() {
        // SHIFT_X 是通用动作，不承载三维组件的专属语义，挂上去会被拒。
        var scene = scene("3d", List.of(globe("globe")), CreativeSceneSpec.Motion.SHIFT_X, "globe");
        assertThrows(HeronBusinessException.class, () -> scene.validate(shot(scene)));
    }

    @Test
    void aRepairDraftWithoutDepthInheritsTheShotProjection() {
        // 模型返工只写变化部分时不会重复声明 depth：三维镜必须继承原镜维度，
        // 否则一次返工就把球面静默降成平面，而且画面还能过闸，没人会发现。
        var original = shot(scene("3d", List.of(globe("globe")), CreativeSceneSpec.Motion.SPIN, "globe"));
        var draft = new CreativeSceneSpec(CreativeSceneSpec.Light.SIDE, List.of(globe("globe")),
            List.of(new CreativeSceneSpec.Action(CreativeSceneSpec.Motion.SPIN, "globe", 0, 1200, 80)), null);
        var bound = CreativeDirector.bindScenes(List.of(original),
            new CreativeDirector.SceneDraft[]{new CreativeDirector.SceneDraft("s1", draft)}, true).get("s1");
        assertNotNull(bound, "缺 depth 的返工草稿仍应可用");
        assertEquals("3d", bound.scene().depth(), "返工继承原镜投影维度，而不是被折成 2d");
        // 初次生成不做这层锁：模型这一轮想用哪种维度是它的创作决定。
        assertNull(CreativeDirector.bindScenes(List.of(original),
            new CreativeDirector.SceneDraft[]{new CreativeDirector.SceneDraft("s1", draft)}).get("s1"),
            "初次生成时 3d 镜收到 2d 草稿应判不成立，退回 Agent");
    }
}
