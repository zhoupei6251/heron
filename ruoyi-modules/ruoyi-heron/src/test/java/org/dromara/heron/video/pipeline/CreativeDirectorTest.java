package org.dromara.heron.video.pipeline;

import org.dromara.heron.domain.creative.*;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.dromara.heron.domain.creative.CreativeContracts.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CreativeDirectorTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 导演输出必须带 2–3 个实质不同的视觉方向候选；各夹具共用两份，高下只在测试自身覆盖的字段上区分。 */
    private static final String DIRECTIONS = """
        "visualDirections":[
          {"id":"d1","school":"剖面图鉴","motif":"会分裂的木块","world":"深蓝工坊：深底米白前景橘黄强调，侧光木纹",
           "recipeRefs":[],"experienceArc":"从一块到满墙，看见倍增停不下来","evidenceFit":"直接演 f1「数量每轮翻倍」",
           "scores":{"hook_3s":4,"early_payoff":4,"mid_progression":5,"peak_focus":4,"visual_sync":5,"picture_motion":4,
             "style_consistency":4,"pacing_variation":4,"no_redundancy":4,"closing_value":4,
             "A1":4,"A2":4,"A3":4,"A4":4,"A5":4,"A6":4}},
          {"id":"d2","school":"纸艺微距","motif":"折叠纸张","world":"米白纸面：米白底墨色前景朱红强调，顶光纸纹",
           "recipeRefs":[],"experienceArc":"从一张纸到一叠层，看见翻倍的厚度","evidenceFit":"用纸张层数对应 f1 的倍数",
           "scores":{"hook_3s":4,"early_payoff":4,"mid_progression":4,"peak_focus":4,"visual_sync":4,"picture_motion":5,
             "style_consistency":4,"pacing_variation":4,"no_redundancy":4,"closing_value":4,
             "A1":4,"A2":4,"A3":4,"A4":4,"A5":4,"A6":4}}
        ]""";
    private static final ProductionRunVo RUN = new ProductionRunVo(1, ProductionBizType.news_explainer, 2, 3, 1, "test", "{}");
    private static final KnowledgeBrief KNOWLEDGE = new KnowledgeBrief("指数增长", "何谓倍增？", "数量每轮翻倍",
        List.of(new Fact("f1", "数量每轮翻倍", List.of("e1"))), List.of(new Evidence("e1", "https://example.org", "数量每轮翻倍")), List.of());
    private static final MusicMap MUSIC = new MusicMap("test", "local:test", "CC0-1.0", "preview+publish", 120, 60_000,
        List.of(new MusicSection("build", 0, 60_000)),
        List.of(new BeatAnchor("a1", 500, .9), new BeatAnchor("a2", 16_000, .8)), List.of(new EnergyPoint(0, .5)));

    @Test
    void freezesMusicalAndVisualParentsBeforePlanningIndependentCaptions() {
        var model = model();
        var director = new CreativeDirector(model);
        var brief = director.brief(RUN, KNOWLEDGE);
        var plan = director.plan(RUN, brief, MUSIC, List.of());
        assertEquals(VideoSpec.VERTICAL_NO_VOICE, plan.storyboard().body().videoSpec());
        assertEquals(List.of("从一到二", "翻倍继续"), plan.storyboard().body().shots().stream().map(ShotPlan::caption).toList());
        assertEquals(List.of(brief.creative().id(), plan.visual().id(), plan.music().id()), plan.storyboard().parentArtifactIds());
        verify(model, never()).chatWithoutUsage(any(), any());
        verify(model).chat(eq(RUN), eq("creative-storyboard"), anyString(), contains("a1"));
    }

    @Test
    void tellsNarrativeModelWhetherTheVideoIsSpoken() {
        // 讲解模式的钩子按「说出口」设计：叙事模型必须在输入里看到音轨方式；不给方式时输入与旧版一致。
        var model = model();
        new CreativeDirector(model).brief(RUN, KNOWLEDGE, NarrationMode.VOICEOVER);
        verify(model).chat(eq(RUN), eq("creative-narrative"), anyString(), contains("\"narrationMode\":\"voiceover\""));
        var legacy = model();
        new CreativeDirector(legacy).brief(RUN, KNOWLEDGE);
        verify(legacy).chat(eq(RUN), eq("creative-narrative"), anyString(), org.mockito.AdditionalMatchers.not(contains("narrationMode")));
    }

    @Test
    void carriesEditorsIntentIntoNarrative() {
        // 人工主题或自动线编辑的一句话判断必须到达叙事模型，否则片子讲的是素材里随手挑的点。
        var run = new ProductionRunVo(1, ProductionBizType.news_explainer, 2, 3, 1, "test",
            "{\"editorial\":{\"editorialIntent\":\"倍增比直觉快得多\",\"storyAngle\":\"从一张纸讲起\"}}");
        var model = model();
        String narrative = model.chat(RUN, "creative-narrative", "", "");
        when(model.chat(eq(run), eq("creative-narrative"), anyString(), anyString())).thenReturn(narrative);
        new CreativeDirector(model).brief(run, KNOWLEDGE, NarrationMode.AUTO);
        verify(model).chat(eq(run), eq("creative-narrative"), anyString(),
            org.mockito.AdditionalMatchers.and(contains("\"intent\":\"倍增比直觉快得多\""), contains("\"storyAngle\":\"从一张纸讲起\"")));
        assertTrue(CreativeDirector.editorialIntent(JSON.readTree("{}")).isEmpty());
    }

    @Test
    void pushesAnUnreadableAccentUntilItPassesContrast() {
        // 深底配更深的强调色（对比不足 3:1）：应被推到能看清，而不是整片退回。
        var world = new World("w1", "深空", "#0b1b2b / #e8e2d6 / #1f2a4a", "冷光", "哑光", "冷");
        var visual = new VisualBible("测试", List.of("母题"), "#0b1b2b / #e8e2d6 / #1f2a4a", "黑体", "哑光",
            "冷光", "固定", "缓慢", "居中", "同一空间", List.of(world), List.of(),
            List.of(new Motif("m1", "木块", "方木块，木纹", List.of("一块", "两块"))));
        var fixed = CreativeDirector.readableWorlds(visual).worlds().getFirst();
        assertEquals(visual.motifs(), CreativeDirector.readableWorlds(visual).motifs());
        var colors = java.util.regex.Pattern.compile("#[0-9a-fA-F]{6}").matcher(fixed.palette()).results()
            .map(java.util.regex.MatchResult::group).toList();
        assertEquals(3, colors.size());
        assertNotEquals(world.palette(), fixed.palette());
        assertTrue(CreativeContracts.contrastHex(colors.get(0), colors.get(2)) >= 3.0,
            "修正后强调色必须达标：" + fixed.palette());
        validateVisual(CreativeDirector.readableWorlds(visual));
    }

    @Test
    void flattensWorldPaletteWrittenAsArray() {
        var model = model();
        // 模型常把色板写成数组；世界嵌在数组里，只扫顶层字段会漏掉它。
        when(model.chat(eq(RUN), eq("creative-visual"), anyString(), anyString())).thenReturn("""
            {"artDirection":"木工台微距","visualMotifs":["木块"],"palette":["#12161f","#f4efe6","#e07a3f"],
             "typography":"本地黑体","materials":"木纹","lighting":"侧光","camera":"俯拍","motion":"逐轮增量",
             "layout":"保留底部字幕带","continuityRules":"始终是同一台面",
             "worlds":[{"id":"w1","name":"木工台","palette":["#12161f","#f4efe6","#e07a3f"],
               "lighting":"左上侧光","material":"木纹","mood":"安静"}],
             "recipeRefs":[],
             "motifs":[{"id":"m1","name":"木块","drawing":"方木块，木纹","states":["一块","两块"]}]}
            """);
        var plan = new CreativeDirector(model).plan(RUN, new CreativeDirector(model).brief(RUN, KNOWLEDGE), MUSIC, List.of());
        assertEquals("#12161f、#f4efe6、#e07a3f", plan.visual().body().worlds().getFirst().palette());
    }

    @Test
    void dropsReferenceCardsThatAreNotInTheVaultIndex() {
        var model = model();
        // 视觉圣经混进一张库里没有的卡：留着它，镜头 Agent 会去读一个不存在的文件。
        when(model.chat(eq(RUN), eq("creative-visual"), anyString(), anyString())).thenReturn("""
            {"artDirection":"木工台微距","visualMotifs":["木块"],"palette":"墨蓝和橘黄","typography":"本地黑体",
             "materials":"木纹","lighting":"侧光","camera":"俯拍","motion":"逐轮增量","layout":"保留底部字幕带",
             "continuityRules":"始终是同一台面",
             "worlds":[{"id":"w1","name":"木工台","palette":"#12161f / #f4efe6 / #e07a3f",
               "lighting":"左上侧光","material":"木纹","mood":"安静"}],
             "recipeRefs":["huashu-art-motion/animation-grammar/y1_kurzgesagt","不存在/卡"],
             "motifs":[{"id":"m1","name":"木块","drawing":"方木块，木纹","states":["一块","两块"]}]}
            """);
        var cards = List.of(new RecipeCard("huashu-art-motion/animation-grammar/y1_kurzgesagt", "3b1b 风格"));
        var plan = new CreativeDirector(model).plan(RUN, new CreativeDirector(model).brief(RUN, KNOWLEDGE), MUSIC, cards);
        assertEquals(List.of("huashu-art-motion/animation-grammar/y1_kurzgesagt"), plan.visual().body().recipeRefs());
    }

    @Test
    void rejectsDisabledProfileBeforeFreezingAndRetriesWithSpecificFeedback() {
        var model = mock(OpenAiModelClient.class);
        when(model.modelName()).thenReturn("fixture-model");
        String response = """
            {"hook":"先猜数量","revelation":"每次翻倍","narrativeStrategy":"先猜后看，反差能让倍增可见",
             "visualMetaphor":"木块","endingIdea":"拉远","durationMs":60000,
             "storyGrammarId":"mystery","outputProfileId":"landscape-16-9",
             "hookPlan":{"type":"counterintuitive","firstFramePromise":"一块木块在画面中央变成两块",
              "curiosityGap":"为什么每次都会多出一倍","hookText":"一块变两块，再变四块？",
              "score":{"specificity":4,"address":4,"stakes":3,"curiosity":5,"brevity":4}},
             "storyBeats":[{"id":"b1","purpose":"看见翻倍","audienceEmotion":"惊讶"}],
             __DIRS__}
            """.replace("__DIRS__", DIRECTIONS);
        when(model.chat(eq(RUN), eq("creative-narrative"), anyString(), anyString()))
            .thenReturn(response, response.replace("landscape-16-9", "vertical-60-90s"));
        var brief = new CreativeDirector(model).brief(RUN, KNOWLEDGE).creative().body();
        assertEquals("vertical-60-90s", brief.outputProfileId());
        assertEquals("mystery", brief.storyGrammarId());
        verify(model).chat(eq(RUN), eq("creative-narrative"), anyString(), contains("未启用"));
    }

    @Test
    void asksAgainWhenHookScoreIsBelowTheThreshold() {
        var model = model();
        String strong = """
            {"hook":"一块物件变成两块","revelation":"同一个规则重复产生指数增长","narrativeStrategy":"先猜再揭示",
             "visualMetaphor":"木块累积","endingIdea":"拉远显示整墙","durationMs":60000,
             "storyGrammarId":"mystery","outputProfileId":"vertical-60-90s",
             "hookPlan":{"type":"counterintuitive","firstFramePromise":"一块木块在空画面里分裂成两块",
              "curiosityGap":"为什么分裂会停不下来","hookText":"如果它每次都会变成两块？",
              "score":{"specificity":4,"address":4,"stakes":3,"curiosity":5,"brevity":4}},
             "storyBeats":[{"id":"b1","purpose":"看见翻倍","audienceEmotion":"惊讶"}],
             __DIRS__}
            """.replace("__DIRS__", DIRECTIONS);
        String weak = strong.replace("\"specificity\":4,\"address\":4,\"stakes\":3,\"curiosity\":5,\"brevity\":4",
            "\"specificity\":2,\"address\":2,\"stakes\":2,\"curiosity\":2,\"brevity\":2");
        when(model.chat(eq(RUN), eq("creative-narrative"), anyString(), anyString())).thenReturn(weak, strong);

        var brief = new CreativeDirector(model).brief(RUN, KNOWLEDGE).creative().body();

        assertEquals(20, brief.hookPlan().total());
        verify(model).chat(eq(RUN), eq("creative-narrative"), anyString(), contains("钩子总分"));
    }

    @Test
    void voiceIsAnExceptionThatRequiresAReason() {
        var model = model();
        when(model.chat(eq(RUN), eq("creative-narrative"), anyString(), anyString())).thenReturn("""
            {"hook":"一场选择实验","revelation":"损失比收益更重","narrativeStrategy":"先做选择再看结果",
             "visualMetaphor":"天平","endingIdea":"天平倾斜","durationMs":60000,
             "storyGrammarId":"dilemma","outputProfileId":"vertical-60-90s",
             "hookPlan":{"type":"identity_callout","firstFramePromise":"你的手正伸向两个托盘中的一个",
              "curiosityGap":"你会选哪个，以及为什么它会让你吃亏","hookText":"你会选左边，还是右边？",
              "score":{"specificity":4,"address":5,"stakes":4,"curiosity":4,"brevity":4}},
             "storyBeats":[{"id":"b1","purpose":"看见偏差","audienceEmotion":"惊讶"}],
             "narrationReason":"概念需要口头推演反例，否则观众看不出偏差",
             __DIRS__}
            """.replace("__DIRS__", DIRECTIONS));
        var plan = new CreativeDirector(model).plan(RUN, new CreativeDirector(model).brief(RUN, KNOWLEDGE), MUSIC,
            "music", List.of(), List.of());
        assertEquals("VOICE", plan.storyboard().body().videoSpec().audioMode());
        assertEquals("概念需要口头推演反例，否则观众看不出偏差",
            plan.storyboard().body().videoSpec().narrationReason());
    }

    @Test
    void motifsSurviveVisualAndStoryboardSanitizing() {
        var plan = new CreativeDirector(model()).plan(RUN, new CreativeDirector(model()).brief(RUN, KNOWLEDGE), MUSIC, List.of());
        assertEquals(List.of("m1"), plan.visual().body().motifs().stream().map(Motif::id).toList());
        assertEquals(List.of("m1"), plan.storyboard().body().shots().getFirst().motifRefs());
    }

    @Test
    void asksTheVisualDirectorAgainWhenNoMotifIsDeclared() {
        var model = model();
        String noMotif = """
            {"artDirection":"木工台微距","visualMotifs":["木块"],"palette":"墅蓝和橘黄","typography":"本地黑体",
             "materials":"木纹","lighting":"侧光","camera":"俯拍","motion":"逐轮增量","layout":"保留底部字幕带",
             "continuityRules":"始终是同一台面",
             "worlds":[{"id":"w1","name":"木工台","palette":"#12161f / #f4efe6 / #e07a3f",
               "lighting":"左上侧光","material":"木纹","mood":"安静"}],"recipeRefs":[]}
            """;
        String withMotif = noMotif.replace("\"recipeRefs\":[]", "\"recipeRefs\":[],\"motifs\":[{\"id\":\"m1\",\"name\":\"木块\","
            + "\"drawing\":\"方木块\",\"states\":[\"一块\",\"两块\"]}]");
        when(model.chat(eq(RUN), eq("creative-visual"), anyString(), anyString())).thenReturn(noMotif).thenReturn(withMotif);
        var plan = new CreativeDirector(model).plan(RUN, new CreativeDirector(model).brief(RUN, KNOWLEDGE), MUSIC, List.of());
        assertEquals(1, plan.visual().body().motifs().size());
        verify(model, times(2)).chat(eq(RUN), eq("creative-visual"), anyString(), anyString());
        verify(model).chat(eq(RUN), eq("creative-visual"), anyString(), contains("母题"));
    }

    @Test
    void fillsMissingEvidenceRefsFromTheNeighbouringShot() {
        // psychology 首跑：模型在重试间摇摆，最后一次 s2 的 evidenceRefs 为空，整片报废。
        var missing = new ShotPlan("s2", 16_000, 60_000, "理解倍增", List.of(), List.of("b1"), "翻倍继续",
            "木块居中", List.of(new VisualAction(16_500, "木块变多", null)), "拉远", "cut",
            List.of(), List.of(), List.of(), "w1", null, List.of("m1"), null);
        var plan = CreativeDirector.fillMissingEvidence(
            List.of(shot("s1", 0, 16_000, "从一到二"), missing), List.of("f1"));
        assertEquals(List.of("f1"), plan.get(1).evidenceRefs(), "缺事实引用时继承前镜");
        assertEquals(List.of("f1"), plan.get(0).evidenceRefs(), "已填的不动");
    }

    @Test
    void rejectsUnverifiedEvidenceBeforeCallingDirector() {
        var model = model();
        var bad = new KnowledgeBrief("指数增长", "何谓倍增？", "数量每轮翻倍",
            List.of(new Fact("f1", "无来源", List.of("missing"))), KNOWLEDGE.evidence(), List.of());
        assertThrows(HeronBusinessException.class, () -> new CreativeDirector(model).brief(RUN, bad));
        verifyNoInteractions(model);
    }

    @Test
    void prefixesSideBySideCompositionInsteadOfRejectingTheWholeStoryboard() {
        // 模型把并排比的构图写成单一主体：自动补「左右并排对照」前缀，不整片重排。
        var model = model();
        ShotPlan s1 = new ShotPlan("s1", 0, 16_000, "理解倍增", List.of("f1"), List.of("b1"), "两种方案并排比较",
            "木块居中", List.of(new VisualAction(500, "木块变多", null)), "定", "cut", List.of(), List.of(), List.of(),
            "w1", null, List.of("m1"), "并排比");
        when(model.chat(eq(RUN), eq("creative-storyboard"), anyString(), anyString()))
            .thenReturn(JSON.writeValueAsString(List.of(s1, shot("s2", 16_000, 60_000, "翻倍继续"))));
        var plan = new CreativeDirector(model).plan(RUN, new CreativeDirector(model).brief(RUN, KNOWLEDGE), MUSIC, List.of());
        assertTrue(plan.storyboard().body().shots().getFirst().composition().startsWith("左右并排对照"),
            "构图应被补写为并排对照：" + plan.storyboard().body().shots().getFirst().composition());
    }

    @Test
    void repairsOnlyTheNamedShotWindowInsteadOfReRequestingTheWholeStoryboard() {
        // 错误点名 s2（画法名非法）：修复面应是 s1+s2 窗口，全量重排的第一次调用只发生一次。
        var model = model();
        var broken = new ShotPlan("s2", 16_000, 60_000, "理解倍增", List.of("f1"), List.of("b1"), "翻倍继续",
            "木块居中", List.of(new VisualAction(16_500, "木块变多", null)), "拉远", "cut",
            List.of(), List.of(), List.of(), "w1", null, List.of("m1"), "乱写的画法");
        when(model.chat(eq(RUN), eq("creative-storyboard"), anyString(), anyString()))
            .thenReturn(JSON.writeValueAsString(List.of(shot("s1", 0, 16_000, "从一到二"), broken)));
        when(model.chat(eq(RUN), eq("creative-storyboard-repair"), anyString(), anyString()))
            .thenReturn(JSON.writeValueAsString(List.of(shot("s1", 0, 16_000, "不该改相邻镜"),
                shot("s2", 16_000, 60_000, "翻倍继续"))));
        var plan = new CreativeDirector(model).plan(RUN, new CreativeDirector(model).brief(RUN, KNOWLEDGE), MUSIC, List.of());
        assertEquals(16_000, plan.storyboard().body().shots().get(1).startMs());
        assertEquals("从一到二", plan.storyboard().body().shots().getFirst().caption());
        verify(model, times(1)).chat(eq(RUN), eq("creative-storyboard"), anyString(), anyString());
        var context = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(model).chat(eq(RUN), eq("creative-storyboard-repair"), anyString(), context.capture());
        var input = JSON.readTree(context.getValue());
        assertTrue(input.path("error").asString().contains("visualMethod"));
        assertEquals(List.of("s2"), JSON.convertValue(input.path("targetShotIds"), List.class));
        assertEquals("a2", input.path("beatAnchors").get(1).path("id").asString());
        assertEquals(0, input.path("windowStartMs").asInt(-1));
        assertEquals(60_000, input.path("windowEndMs").asInt(-1));
    }

    @Test
    void repairsAnOpeningActionThatHasNoTimeToShowItsResult() {
        var model = model();
        var tail = shot("s2", 16_000, 60_000, "翻倍继续");
        var late = new ShotPlan("s1", 0, 16_000, "理解倍增", List.of("f1"), List.of("b1"), "从一到二",
            "木块居中", List.of(new VisualAction(500, "木块入场", null),
                new VisualAction(12_793, "木块变多", null)), "固定", "cut", List.of(), List.of(), List.of(),
            "w1", null, List.of("m1"));
        var fixed = new ShotPlan("s1", 0, 16_000, "理解倍增", List.of("f1"), List.of("b1"), "从一到二",
            "木块居中", List.of(new VisualAction(500, "木块入场", null),
                new VisualAction(11_600, "木块变多", null)), "固定", "cut", List.of(), List.of(), List.of(),
            "w1", null, List.of("m1"));
        when(model.chat(eq(RUN), eq("creative-storyboard"), anyString(), anyString()))
            .thenReturn(JSON.writeValueAsString(List.of(late, tail)));
        when(model.chat(eq(RUN), eq("creative-storyboard-repair"), anyString(), anyString()))
            .thenReturn(JSON.writeValueAsString(List.of(fixed, tail)));

        var director = new CreativeDirector(model);
        var plan = director.plan(RUN, director.brief(RUN, KNOWLEDGE), MUSIC, List.of());

        assertEquals(11_600, plan.storyboard().body().shots().getFirst().actions().getLast().timeMs());
        verify(model).chat(eq(RUN), eq("creative-storyboard"), anyString(), anyString());
        verify(model).chat(eq(RUN), eq("creative-storyboard-repair"), anyString(), contains("11600"));
    }

    @Test
    void closesModelTimelineGapAutomaticallyInsteadOfRetryingTheStoryboard() {
        // 模型给的 500ms 间隙应在 sanitize 里接齐（并进前镜），不消耗分镜重排。
        var music = new MusicMap("test", "local:test", "CC0-1.0", "preview+publish", 120, 60_000,
            List.of(new MusicSection("build", 0, 60_000)),
            List.of(new BeatAnchor("a1", 500, .9), new BeatAnchor("a2", 16_500, .8)),
            List.of(new EnergyPoint(0, .5)));
        var model = model();
        when(model.chat(eq(RUN), eq("creative-storyboard"), anyString(), anyString()))
            .thenReturn(JSON.writeValueAsString(List.of(shot("s1", 0, 16_000, "从一到二"),
                shot("s2", 16_500, 60_000, "翻倍继续"))));
        var plan = new CreativeDirector(model).plan(RUN, new CreativeDirector(model).brief(RUN, KNOWLEDGE), music, List.of());
        assertEquals(16_500, plan.storyboard().body().shots().get(1).startMs());
        assertEquals(16_500, plan.storyboard().body().shots().getFirst().endMs(), "间隙并进前镜");
        verify(model, never()).chat(eq(RUN), eq("creative-storyboard-repair"), anyString(), anyString());
    }

    @Test
    void repairsATypedSceneSoTheComponentSurvivesRework() {
        var model = model();
        when(model.chat(eq(RUN), eq("creative-scene-plan"), anyString(), anyString())).thenReturn("""
            [{"shotId":"s1","scene":{"light":"SIDE","entities":[
              {"id":"scale","shape":"BALANCE","x":50,"y":40,"width":70,"height":48,
               "tone":"INK","material":"METAL","balance":{"leftLoaded":true,"rightLoaded":false,"tiltDegrees":18}}],
              "actions":[{"motion":"TILT_RIGHT","target":"scale","event":1,"durationMs":600,"amount":70}]}}]
            """);
        var visual = new VisualBible("测试", List.of("天平"), "#12161f / #f4efe6 / #e07a3f", "黑体", "哑光",
            "冷光", "固定", "缓慢", "居中", "同一空间",
            List.of(new World("w1", "冷灰", "#12161f / #f4efe6 / #e07a3f", "侧光", "金属", "冷")), List.of(),
            List.of(new Motif("m1", "天平", "同轴双盘", List.of("平衡", "倾斜"), 42L, "双盘共用梁"),
                new Motif("m2", "无关", "独立图形", List.of("保持"))));
        var scene = new CreativeSceneSpec(
            CreativeSceneSpec.Light.SIDE,
            List.of(new CreativeSceneSpec.Entity("scale",
                CreativeSceneSpec.Shape.BALANCE, 50, 40, 70, 48,
                CreativeSceneSpec.Tone.INK,
                CreativeSceneSpec.Material.METAL,
                new CreativeSceneSpec.Balance(true, false, 6))),
            List.of(new CreativeSceneSpec.Action(
                CreativeSceneSpec.Motion.TILT_RIGHT, "scale", 1, 600, 60)));
        var typed = new ShotPlan("s1", 0, 4_000, "理解倍增", List.of("f1"), List.of("b1"), "右盘下沉", "天平居中",
            List.of(new VisualAction(500, "就位", null), new VisualAction(1_500, "右盘下沉", null)),
            "固定", "cut", List.of(), List.of(), List.of(), "w1", scene, List.of("m1"));

        var repaired = new CreativeDirector(model).repairScene(RUN, visual, typed, "右盘下沉看不见");

        assertNotNull(repaired, "返工应给出新的声明式场景，而不是回落手写 HTML");
        assertEquals(18, repaired.scene().entities().getFirst().balance().tiltDegrees());
        var context = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(model).chat(eq(RUN), eq("creative-scene-plan"), anyString(), context.capture());
        var input = JSON.readTree(context.getValue());
        assertEquals("右盘下沉看不见", input.path("feedback").asString());
        assertEquals(1, input.path("motifs").size());
        assertEquals("双盘共用梁", input.path("motifs").get(0).path("geometry").asString());
    }

    @Test
    void typedRepairFallsBackWhenTheModelReturnsNothingUsable() {
        var model = model();
        when(model.chat(eq(RUN), eq("creative-scene-plan"), anyString(), anyString())).thenReturn("[]");
        var visual = new VisualBible("测试", List.of("天平"), "#12161f / #f4efe6 / #e07a3f", "黑体", "哑光",
            "冷光", "固定", "缓慢", "居中", "同一空间",
            List.of(new World("w1", "冷灰", "#12161f / #f4efe6 / #e07a3f", "侧光", "金属", "冷")), List.of(), List.of());
        var scene = new CreativeSceneSpec(
            CreativeSceneSpec.Light.SIDE,
            List.of(new CreativeSceneSpec.Entity("scale",
                CreativeSceneSpec.Shape.BALANCE, 50, 40, 70, 48,
                CreativeSceneSpec.Tone.INK,
                CreativeSceneSpec.Material.METAL,
                new CreativeSceneSpec.Balance(true, false, 6))),
            List.of(new CreativeSceneSpec.Action(
                CreativeSceneSpec.Motion.TILT_RIGHT, "scale", 1, 600, 60)));
        var typed = new ShotPlan("s1", 0, 4_000, "理解倍增", List.of("f1"), List.of("b1"), "右盘下沉", "天平居中",
            List.of(new VisualAction(500, "就位", null), new VisualAction(1_500, "右盘下沉", null)),
            "固定", "cut", List.of(), List.of(), List.of(), "w1", scene, List.of());

        assertNull(new CreativeDirector(model).repairScene(RUN, visual, typed, "右盘下沉看不见"));
    }

    private static OpenAiModelClient model() {
        var model = mock(OpenAiModelClient.class);
        when(model.modelName()).thenReturn("fixture-model");
        when(model.chat(eq(RUN), eq("creative-narrative"), anyString(), anyString())).thenReturn("""
            {"hook":"一块物件变成两块","revelation":"同一个规则重复产生指数增长","narrativeStrategy":"先猜再揭示",
             "visualMetaphor":"木块累积","endingIdea":"拉远显示整墙","durationMs":60000,
             "storyGrammarId":"mystery","outputProfileId":"vertical-60-90s",
             "hookPlan":{"type":"counterintuitive","firstFramePromise":"一块木块在空画面里分裂成两块",
              "curiosityGap":"为什么分裂会停不下来","hookText":"如果它每次都会变成两块？",
              "score":{"specificity":4,"address":4,"stakes":3,"curiosity":5,"brevity":4}},
             "storyBeats":[{"id":"b1","purpose":"看见翻倍","audienceEmotion":"惊讶"}],
             __DIRS__}
            """.replace("__DIRS__", DIRECTIONS));
        when(model.chat(eq(RUN), eq("creative-visual"), anyString(), anyString())).thenReturn("""
            {"artDirection":"木工台微距","visualMotifs":["木块"],"palette":"墨蓝和橘黄","typography":"本地黑体",
             "materials":"木纹","lighting":"侧光","camera":"俯拍","motion":"逐轮增量","layout":"保留底部字幕带",
             "continuityRules":"始终是同一台面",
             "worlds":[{"id":"w1","name":"木工台","palette":"#12161f / #f4efe6 / #e07a3f",
               "lighting":"左上侧光","material":"木纹","mood":"安静"}],
             "recipeRefs":["huashu-art-motion/animation-grammar/y1_kurzgesagt"],
             "motifs":[{"id":"m1","name":"木块","drawing":"方木块，木纹","states":["一块","两块"]}]}
            """);
        List<ShotPlan> shots = List.of(shot("s1", 0, 16_000, "从一到二"), shot("s2", 16_000, 60_000, "翻倍继续"));
        when(model.chat(eq(RUN), eq("creative-storyboard"), anyString(), anyString())).thenReturn(JSON.writeValueAsString(shots));
        return model;
    }

    private static ShotPlan shot(String id, int start, int end, String caption) {
        return new ShotPlan(id, start, end, "理解倍增", List.of("f1"), List.of("b1"), caption, "木块居中",
            List.of(new VisualAction(start, "木块变多", null)), "拉远", "cut", List.of(), List.of(), List.of(), "w1",
            null, List.of("m1"));
    }
}
