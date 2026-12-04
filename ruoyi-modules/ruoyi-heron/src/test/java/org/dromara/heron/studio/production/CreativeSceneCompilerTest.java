package org.dromara.heron.studio.production;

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
    void comparisonBarsKeepTheirRelativeLengthWhenBothAreSubjects() {
        // 两倍长条对照：两条都被放大时若各自拉到 55，会变成等长，比例本身消失。
        var spec = new org.dromara.heron.domain.CreativeSceneSpec(
            Light.TOP,
            List.of(new Entity("scale", Shape.BALANCE, 50, 29, 57, 44, Tone.INK, Material.METAL,
                    new org.dromara.heron.domain.CreativeSceneSpec.Balance(true, false, 21)),
                new Entity("gain-bar", Shape.PLANE, 41, 57, 14, 5, Tone.INK, Material.MATTE),
                new Entity("loss-bar", Shape.PLANE, 48, 64, 28, 5, Tone.ACCENT, Material.MATTE)),
            List.of(new Action(Motion.REVEAL, "gain-bar", 0, 800, 50),
                new Action(Motion.REVEAL, "loss-bar", 1, 800, 50)));
        var normalized = spec.normalized();
        int gain = normalized.entities().get(1).width();
        int loss = normalized.entities().get(2).width();
        assertTrue(gain >= 18, "短条也要可辨：" + gain);
        assertEquals(2.0, (double) loss / gain, 0.15, "长条要保持约两倍：" + gain + " / " + loss);
        assertTrue(normalized.entities().get(2).y() > normalized.entities().get(1).y(),
            "两条对照不能压到同一高度：" + normalized.entities().get(1).y() + " / " + normalized.entities().get(2).y());
        int gainLeft = normalized.entities().get(1).x() - normalized.entities().get(1).width() / 2;
        int lossLeft = normalized.entities().get(2).x() - normalized.entities().get(2).width() / 2;
        assertTrue(Math.abs(gainLeft - lossLeft) <= 1, "共左端不能错位：" + gainLeft + " / " + lossLeft);
    }

    @Test
    void revealOnlyLabelsKeepTheirDeclaredSize() {
        // 选项卡只被 REVEAL 点名：它是标签，不是承载变化的主体，不能拉到 55% 出画。
        var spec = new org.dromara.heron.domain.CreativeSceneSpec(
            Light.SIDE,
            List.of(new Entity("scale", Shape.BALANCE, 50, 39, 70, 49, Tone.INK, Material.METAL,
                    new org.dromara.heron.domain.CreativeSceneSpec.Balance(false, false, 0)),
                new Entity("choice-card", Shape.PLANE, 84, 11, 16, 9, Tone.ACCENT, Material.MATTE)),
            List.of(new Action(Motion.LOAD_RIGHT, "scale", 0, 400, 60),
                new Action(Motion.REVEAL, "choice-card", 1, 300, 50)));
        var normalized = spec.normalized();
        assertEquals(16, normalized.entities().get(1).width(), "选项卡保持声明尺寸");
        assertEquals(84, normalized.entities().get(1).x(), "选项卡保持声明位置");
    }

    @Test
    void componentsOnlyAcceptTheirOwnMotionSet() {
        assertTrue(org.dromara.heron.domain.CreativeSceneSpec.components()
            .containsKey(org.dromara.heron.domain.CreativeSceneSpec.Shape.BALANCE));
        // 普通形状不接受组件动作。
        var sphere = new org.dromara.heron.domain.CreativeSceneSpec(
            Light.SIDE,
            List.of(new Entity("seed", Shape.SPHERE, 50, 40, 70, 45, Tone.ACCENT, Material.GLASS)),
            List.of(new Action(Motion.LOAD_RIGHT, "seed", 0, 400, 50)));
        assertThrows(HeronBusinessException.class, () -> sphere.validate(shot(sphere)));
        // 组件不接受通用动作。
        var scale = new org.dromara.heron.domain.CreativeSceneSpec(
            Light.SIDE,
            List.of(new Entity("scale", Shape.BALANCE, 50, 40, 70, 45, Tone.INK, Material.METAL,
                new org.dromara.heron.domain.CreativeSceneSpec.Balance(false, false, 0))),
            List.of(new Action(Motion.GROW, "scale", 0, 400, 50)));
        assertThrows(HeronBusinessException.class, () -> scale.validate(shot(scale)));
    }

    @Test
    void unloadingAnEmptyPanFailsInsteadOfRenderingAStillFrame() {
        var scene = new org.dromara.heron.domain.CreativeSceneSpec(
            Light.SIDE,
            List.of(new Entity("scale", Shape.BALANCE, 50, 40, 70, 45, Tone.INK, Material.METAL,
                new org.dromara.heron.domain.CreativeSceneSpec.Balance(false, false, 0))),
            List.of(new Action(Motion.UNLOAD_RIGHT, "scale", 0, 400, 60)));
        var error = assertThrows(HeronBusinessException.class, () -> scene.validate(shot(scene)));
        assertTrue(error.getMessage().contains("卸载与盘内状态矛盾"), error.getMessage());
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
    void fittingCompletesAnOpeningActionBeforeThePreviewCutoff() {
        var scene = shot(new Action(Motion.PUSH, "camera", 0, 2_000, 60)).scene();
        var opening = new ShotPlan("s4", 9_334, 12_794, "看见变化", List.of(), List.of(), "字幕", "构图",
            List.of(new VisualAction(10_670, "砝码抽离", null)), "固定", "cut", List.of(), List.of(), List.of(), "w1", scene);

        assertEquals(1_330, scene.fitted(opening).actions().getFirst().durationMs());
    }

    @Test
    void balanceRigKeepsItsInitialStateAndCompilesTimedMechanics() {
        var response = """
            [{"shotId":"s1","scene":{"light":"SIDE","entities":[
              {"id":"Scale","shape":"BALANCE","x":50,"y":40,"width":70,"height":45,
               "tone":"INK","material":"METAL","balance":{"rightLoaded":true,"tiltDegrees":0}}],
              "actions":[{"motion":"TILT_RIGHT","target":"Scale","event":1,"durationMs":400,"amount":30},
                         {"motion":"UNLOAD_RIGHT","target":"Scale","event":0,"durationMs":400,"amount":75}]}}]
            """;
        var original = new ShotPlan("s1", 0, 3_000, "看见失衡", List.of(), List.of(), "砝码移开，右盘却下沉", "天平",
            List.of(new VisualAction(700, "取下右侧砝码", null), new VisualAction(1_300, "右盘下沉", null)),
            "固定", "cut", List.of(), List.of(), List.of(), "w1");
        var drafts = CreativeDirector.parseScenes(response);
        assertTrue(drafts[0].scene().entities().getFirst().balance().rightLoaded(), "解析保留初始装载");
        assertTrue(drafts[0].scene().normalized().entities().getFirst().balance().rightLoaded(), "归一化保留初始装载");
        var bound = CreativeDirector.bindScenes(List.of(original), drafts);
        var compiled = CreativeSceneCompiler.compile(bound.get("s1"));
        assertEquals(List.of("balance", "unload_right", "tilt_right"), compiled.components());
        assertTrue(compiled.html().contains("\"rightLoaded\":true"));
        assertTrue(compiled.html().contains("\"startMs\":700"));
        assertTrue(compiled.html().contains("\"startMs\":1300"));
    }

    @Test
    void everyRegisteredShapeIsDrawnAndVisibleToTheModel() throws Exception {
        String runtime = new org.springframework.core.io.ClassPathResource("director/creative-scene.js")
            .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        for (Shape shape : Shape.values()) {
            assertTrue(runtime.contains("case '" + shape.name() + "'"), "场景运行时缺少绘制：" + shape);
            assertTrue(componentPrompt().contains(shape.name()), "提示词缺少形状：" + shape);
        }
        assertTrue(componentPrompt().contains("选型速查"), "提示词缺少组件选型速查");
        for (var component : components().values()) {
            assertFalse(component.guidance().isBlank(), "组件缺少提示词说明：" + component.shape());            for (Motion motion : component.motions()) {
                assertTrue(componentPrompt().contains(motion.name()), "提示词缺少组件动作：" + motion);
            }
            // 一个组件的说明不能教模型把别的组件动作挂到它身上。
            for (var other : components().values()) {
                for (Motion motion : other.motions()) {
                    if (!component.motions().contains(motion)) {
                        assertFalse(component.guidance().contains(motion.name()),
                            component.shape() + " 的说明提到了别的组件动作 " + motion);
                    }
                }
            }
        }
    }

    @Test
    void proportionBarFillsAndEmptiesByWholeSegments() {
        var scene = new org.dromara.heron.domain.CreativeSceneSpec(Light.SIDE,
            List.of(new Entity("bar", Shape.PROPORTION, 50, 40, 80, 30, Tone.INK, Material.MATTE,
                null, new Proportion(4, 1), null)),
            List.of(new Action(Motion.PART_GROW, "bar", 0, 500, 50),
                new Action(Motion.PART_SHRINK, "bar", 1, 500, 25)));
        var shot = new ShotPlan("s1", 0, 3_000, "看见比例", List.of(), List.of(), "四段里点亮三段", "比例条",
            List.of(new VisualAction(400, "增加两段", null), new VisualAction(1_200, "减少一段", null)),
            "固定", "cut", List.of(), List.of(), List.of(), "w1", scene);
        var compiled = CreativeSceneCompiler.compile(shot);
        assertEquals(List.of("proportion", "part_grow", "part_shrink"), compiled.components());
        assertTrue(compiled.html().contains("\"segments\":4"));
        // 1 + round(0.5×4)=3，再减 round(0.25×4)=1 段：越界增减是静默无效动作，直接拒。
        var beyond = new org.dromara.heron.domain.CreativeSceneSpec(Light.SIDE,
            List.of(new Entity("bar", Shape.PROPORTION, 50, 40, 80, 30, Tone.INK, Material.MATTE,
                null, new Proportion(4, 3), null)),
            List.of(new Action(Motion.PART_GROW, "bar", 0, 500, 50)));
        var error = assertThrows(HeronBusinessException.class, () -> beyond.validate(shot(beyond)));
        assertTrue(error.getMessage().contains("比例条越界增减"), error.getMessage());
    }

    @Test
    void timelineAdvancesOnlyWithinItsNodes() {
        var scene = new org.dromara.heron.domain.CreativeSceneSpec(Light.TOP,
            List.of(new Entity("story", Shape.TIMELINE, 50, 45, 85, 26, Tone.INK, Material.MATTE,
                null, null, new Timeline(5, 0))),
            List.of(new Action(Motion.ADVANCE, "story", 0, 600, 50),
                new Action(Motion.MARK, "story", 1, 600, 100),
                new Action(Motion.HIGHLIGHT, "story", 2, 400, 50)));
        var shot = new ShotPlan("s1", 0, 3_000, "看见进程", List.of(), List.of(), "推进到最后一个节点", "时间线",
            List.of(new VisualAction(300, "前进两个节点", null), new VisualAction(900, "跳到末节点", null),
                new VisualAction(1_500, "闪一下第三节点", null)),
            "固定", "cut", List.of(), List.of(), List.of(), "w1", scene);
        var compiled = CreativeSceneCompiler.compile(shot);
        assertEquals(List.of("timeline", "advance", "mark", "highlight"), compiled.components());
        assertTrue(compiled.html().contains("\"nodes\":5"));
        // 0 + round(0.5×4)=2 后已在末节点，再前进越界：静默夹紧会被拒。
        var beyond = new org.dromara.heron.domain.CreativeSceneSpec(Light.TOP,
            List.of(new Entity("story", Shape.TIMELINE, 50, 45, 85, 26, Tone.INK, Material.MATTE,
                null, null, new Timeline(5, 4))),
            List.of(new Action(Motion.ADVANCE, "story", 0, 600, 50)));
        var error = assertThrows(HeronBusinessException.class, () -> beyond.validate(shot(beyond)));
        assertTrue(error.getMessage().contains("时间线前进越过末节点"), error.getMessage());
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

    @Test
    void provenanceRecordsWhoProducedThePageAndHowBigEachPartIs() {
        var compiled = CreativeSceneCompiler.compile(shot(new Action(Motion.REPLICATE, "seed", 0, 900, 70)));
        var provenance = compiled.provenance();
        assertEquals("compiler", provenance.producer());
        assertEquals("2d", provenance.depth());
        assertEquals(compiled.html().length(), provenance.htmlChars());
        assertEquals(provenance.scene().length(), provenance.sceneChars());
        assertEquals(CreativeSceneCompiler.runtimeChars("2d"), provenance.runtimeChars());
        assertTrue(provenance.scene().contains("\"entities\""), "账本要留下可回灌的声明原文：" + provenance.scene());
    }

    @Test
    void spatialRepairSendsTheSceneInsteadOfTheCompiledPage() {
        var shot = spatial();
        var compiled = CreativeSceneCompiler.compile(shot);
        assertEquals("3d", compiled.provenance().depth());
        assertEquals(CreativeSceneCompiler.runtimeChars("3d"), compiled.provenance().runtimeChars());

        var source = new CreativeScenes.RepairSource(compiled.html(), compiled.provenance());
        String base = CreativeScenes.repairBase(source, shot);
        assertTrue(base.contains("\"entities\""), "声明式返工要送声明原文：" + base);
        assertFalse(base.contains("<!doctype html>"), "不送编译出来的整页");
        assertTrue(base.length() < 5_000, "声明应比产物小一个数量级：" + base.length());
        // 预算 = 模板余量 + 运行时自述 token：3D 多内联的投影实现由账本补齐，不靠第二档魔法数字。
        assertEquals(RepairBudget.RUNTIME_BASE_TOKENS + CreativeSceneCompiler.runtimeTokens("3d"),
            CreativeScenes.repairSourceLimit(source, shot));
        assertTrue(RepairBudget.tokens(compiled.html()) <= CreativeScenes.repairSourceLimit(source, shot),
            "预算公式要装得下它自己编出来的 3D 稿 tokens=" + RepairBudget.tokens(compiled.html()));
    }

    @Test
    void aPageWithoutAProvenanceFallsBackToTheHandwrittenBudget() {
        // 没有 scene 才是真手写镜头：账本丢了也只能按 HTML 本体给预算。
        var shot = handwritten();
        String page = "<!doctype html><html><body>" + "x".repeat(20_000) + "</body></html>";
        var source = new CreativeScenes.RepairSource(page, null);
        assertEquals(RepairBudget.SOURCE_TOKENS, CreativeScenes.repairSourceLimit(source, shot),
            "手写镜没有运行时，按手写档");
        assertTrue(CreativeScenes.repairBase(source, shot).contains(page), "预算内仍回灌 HTML");
        // 超预算只送意见：宁可让模型凭意见重画，也不把上下文挤爆导致定点修改失效。
        // 判据是 token：36001 个 ASCII 字符约 9001 token，刚过手写档。
        var oversize = new CreativeScenes.RepairSource("x".repeat(36_001), null);
        assertEquals("", CreativeScenes.repairBase(oversize, shot));
        // 有 scene 的镜头即使账本丢了也不掉档：用本镜 depth 兜底算运行时，仍走声明式预算。
        var declarative = shot(new Action(Motion.REPLICATE, "seed", 0, 900, 70));
        assertEquals(RepairBudget.RUNTIME_BASE_TOKENS + CreativeSceneCompiler.runtimeTokens("2d"),
            CreativeScenes.repairSourceLimit(new CreativeScenes.RepairSource(page, null), declarative));
    }

    private static ShotPlan handwritten() {
        return new ShotPlan("s1", 0, 4_000, "测试", List.of(), List.of(), "字幕", "构图",
            List.of(new VisualAction(600, "变化", null)), "固定", "cut", List.of(), List.of(), List.of(), "w1", null);
    }

    private static ShotPlan spatial() {
        var globe = new Entity("globe", Shape.GLOBE, 50, 46, 70, 70, Tone.INK, Material.MATTE,
            null, null, null, new Globe(List.of(new GlobePoint(31, 121, 90))), null, null);
        return new ShotPlan("s1", 0, 4_000, "测试", List.of(), List.of(), "字幕", "构图",
            List.of(new VisualAction(600, "旋转", null)), "固定", "cut", List.of(), List.of(), List.of(), "w1",
            new org.dromara.heron.domain.CreativeSceneSpec(Light.SIDE, List.of(globe),
                List.of(new Action(Motion.SPIN, "globe", 0, 1_200, 80)), "3d"));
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
