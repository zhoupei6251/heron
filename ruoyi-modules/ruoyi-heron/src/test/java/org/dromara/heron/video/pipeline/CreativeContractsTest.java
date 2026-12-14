package org.dromara.heron.video.pipeline;

import org.dromara.heron.domain.creative.*;
import org.dromara.heron.domain.HeronBusinessException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.dromara.heron.domain.creative.CreativeContracts.*;
import static org.junit.jupiter.api.Assertions.*;

class CreativeContractsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final KnowledgeBrief KNOWLEDGE = new KnowledgeBrief("复利", "何为复利？", "收益重新投入",
        List.of(new Fact("f1", "收益重新投入本金", List.of("e1"))),
        List.of(new Evidence("e1", "https://example.org/compound", "每期收益重新投入本金")), List.of());
    private static final CreativeBrief BRIEF = new CreativeBrief("本金会长大吗？", "只看每期利率", "收益也会生利息",
        "先展示翻倍，再解释机制", "滚雪球", "拉远揭示", 60_000, List.of(new StoryBeat("b1", "解释累积", "惊讶")), null);
    private static final VisualBible VISUAL = new VisualBible("冬日纪实", List.of("雪球"), "暖白和墨蓝", "本地黑体",
        "雪粉", "侧逆光", "拉远", "加速滚动", "底部保留字幕安全区", "同一雪坡",
        List.of(new World("w1", "雪坡清晨", "#0d1520 / #f2ede4 / #e0563f", "侧逆光", "雪粉", "安静"),
            new World("w2", "雪夜街灯", "#101014 / #e8e2d6 / #f0b429", "顶光", "湿沥青", "冷")),
        List.of("huashu-art-motion/animation-grammar/y1_kurzgesagt"), List.of());
    private static final VisualBible MOTIF_VISUAL = VISUAL.withMotifs(List.of(
        new Motif("m1", "雪球", "白色哑光圆球，直径随坡度变大", List.of("拳头大", "磨盘大"))));
    private static final MusicMap MUSIC = new MusicMap("test-track", "local:test-track", "CC0-1.0", "preview+publish", 120, 60_000,
        List.of(new MusicSection("intro", 0, 10_000), new MusicSection("build", 10_000, 60_000)),
        List.of(new BeatAnchor("a1", 500, .8), new BeatAnchor("a3", 9_000, .7),
            new BeatAnchor("a2", 10_500, .9), new BeatAnchor("a4", 22_000, .6)), List.of(new EnergyPoint(0, .4)));

    @Test
    void validatesTimelineIndependentOfEvidenceAndStoryBeatCounts() {
        var shots = List.of(shot("s1", 0, 9000, "f1", "a1"), shot("s2", 9000, 22_000, "f1", "a2"),
            shot("s3", 22_000, 60_000, "f1", null));
        var storyboard = new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots);
        validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, storyboard);
        assertEquals(3, storyboard.shots().size());
        assertEquals(30, storyboard.videoSpec().fps());
    }

    @Test
    void refusesTimelineGapsAndReferencesOutsideFrozenInputs() {
        invalid(List.of(shot("s1", 0, 10_000, "f1", "a1"), shot("s2", 10_001, 60_000, "f1", "a2")));
        invalid(List.of(shot("s1", 0, 10_000, "invented", "a1"), shot("s2", 10_000, 60_000, "f1", "a2")));
        invalid(List.of(shot("s1", 0, 10_000, "f1", "a2"), shot("s2", 10_000, 60_000, "f1", "a2")));
    }

    @Test
    void refusesCaptionThatCannotBeReadBeforeTheCut() {
        invalid(List.of(shot("s1", 0, 2_000, "f1", "a1", "这是一个故意写得很长的字幕句子用来验证阅读时间"),
            shot("s2", 2_000, 60_000, "f1", null)));
    }

    @Test
    void refusesCutsThatMissBeatAnchors() {
        invalid(List.of(shot("s1", 0, 9_500, "f1", "a1"), shot("s2", 9_500, 60_000, "f1", "a2")));
    }

    @Test
    void refusesShotThatPicksAnUndeclaredWorld() {
        var shots = List.of(inWorld("s1", 0, 9000, "w1"), inWorld("s2", 9000, 22000, "w9"),
            inWorld("s3", 22000, 40000, "w9"), inWorld("s4", 40000, 60_000, "w1"));
        assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots)));
    }

    @Test
    void refusesWorldsThatChangeAtEveryShot() {
        // 四镜四换等于每镜换皮，色彩没有段落感：世界必须成段。
        var shots = List.of(inWorld("s1", 0, 9000, "w1"), inWorld("s2", 9000, 22000, "w2"),
            inWorld("s3", 22000, 40000, "w1"), inWorld("s4", 40000, 60_000, "w2"));
        assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots)));
    }

    @Test
    void acceptsTwoWorldsCoveringConsecutiveShots() {
        var shots = List.of(inWorld("s1", 0, 9000, "w1"), inWorld("s2", 9000, 22000, "w1"),
            inWorld("s3", 22000, 40000, "w2"), inWorld("s4", 40000, 60_000, "w2"));
        validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots));
    }

    @Test
    void refusesWorldWhoseForegroundCannotBeReadOnItsBackground() {
        // 真跑里出现过深空底配深蓝前景（#05070A / #3A4A5A），渲染期必挂 contrast_aa_failure。
        var bad = new VisualBible("冬日纪实", List.of("雪球"), "暖白和墨蓝", "本地黑体", "雪粉", "侧逆光", "拉远",
            "加速滚动", "底部保留字幕安全区", "同一雪坡",
            List.of(new World("w1", "深空", "#05070a / #3a4a5a / #ff8c42", "无环境光", "哑光", "冷")), List.of(), List.of());
        var error = assertThrows(HeronBusinessException.class, () -> validateVisual(bad));
        assertTrue(error.getMessage().contains("对比度不足"), error.getMessage());
    }

    @Test
    void trimsCaptionToTheReadableBudget() {
        assertEquals("一二三四五六七八", readableCaption("一二三四五六七八九十", 2_000));
        assertEquals("前半句，", readableCaption("前半句，后半句很长", 2_000));
        assertEquals("短句", readableCaption("短句", 2_000));
        // 预算不足四字说明镜头本身太短，不在这里掩盖，交回硬校验。
        assertEquals("一二三四五六七八九十", readableCaption("一二三四五六七八九十", 1_000));
    }

    @Test
    void artifactIdentityIncludesFrozenParentsAndSurvivesJsonRoundTrip() {
        var first = freeze("KnowledgeBrief", KNOWLEDGE, "input-v1", List.of());
        var revised = freeze("KnowledgeBrief", KNOWLEDGE, "input-v2", List.of());
        var brief = freeze("CreativeBrief", BRIEF, "prompt-v1", List.of(first.id()));
        assertEquals(first, freeze("KnowledgeBrief", KNOWLEDGE, "input-v1", List.of()));
        assertEquals(first.outputHash(), revised.outputHash());
        assertNotEquals(first.id(), revised.id());
        assertNotEquals(brief.id(), freeze("CreativeBrief", BRIEF, "prompt-v1", List.of(revised.id())).id());
        var type = JSON.getTypeFactory().constructParametricType(Artifact.class, KnowledgeBrief.class);
        assertEquals(first, JSON.readValue(JSON.writeValueAsString(first), type));
    }

    @Test
    void refusesShotThatCitesAnUndeclaredMotif() {
        var shots = List.of(motif("s1", 0, 9000, "w1", "m1"), motif("s2", 9000, 22_000, "w1", "m9"),
            motif("s3", 22_000, 40_000, "w2", "m1"), motif("s4", 40_000, 60_000, "w2", "m1"));
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, BRIEF, MOTIF_VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots)));
        assertTrue(error.getMessage().contains("m9"), error.getMessage());
    }

    @Test
    void refusesMotifThatAppearsInOnlyOneShot() {
        // 母题只出现一镜就不是母题，跨镜一致性无从谈起。
        var shots = List.of(motif("s1", 0, 9000, "w1", "m1"), motif("s2", 9000, 22_000, "w1", null),
            motif("s3", 22_000, 40_000, "w2", null), motif("s4", 40_000, 60_000, "w2", null));
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, BRIEF, MOTIF_VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots)));
        assertTrue(error.getMessage().contains("母题"), error.getMessage());
    }

    @Test
    void acceptsMotifReusedAcrossShots() {
        var shots = List.of(motif("s1", 0, 9000, "w1", "m1"), motif("s2", 9000, 22_000, "w1", null),
            motif("s3", 22_000, 40_000, "w2", "m1"), motif("s4", 40_000, 60_000, "w2", null));
        validate(KNOWLEDGE, BRIEF, MOTIF_VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots));
    }

    @Test
    void legacyArtifactsWithoutMotifsStillDeserializeAndValidate() {
        // 已冻结产物里没有 motifs/motifRefs 字段：读回为空列表，校验跳过母题规则。
        var visualNode = (tools.jackson.databind.node.ObjectNode) JSON.readTree(JSON.writeValueAsString(VISUAL));
        visualNode.remove("motifs");
        var visual = JSON.treeToValue(visualNode, VisualBible.class);
        assertTrue(visual.motifs().isEmpty());
        var shotNode = (tools.jackson.databind.node.ObjectNode) JSON.readTree(
            JSON.writeValueAsString(shot("s1", 0, 60_000, "f1", null)));
        shotNode.remove("motifRefs");
        var shot = JSON.treeToValue(shotNode, ShotPlan.class);
        assertTrue(shot.motifRefs().isEmpty());
        validate(KNOWLEDGE, BRIEF, visual, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, List.of(shot)));
    }

    @Test
    void refusesMotifWithoutDrawingOrStates() {
        var bad = VISUAL.withMotifs(List.of(new Motif("m1", "雪球", " ", List.of())));
        assertThrows(HeronBusinessException.class, () -> validateVisual(bad));
    }

    @Test
    void shortfallMessageNamesTheLastEndTheTargetAndTheGap() {
        // 模型重试时只看得到错误信息：只说「未覆盖全片」它不知道差多少，三次都没修对。
        var shots = List.of(shot("s1", 0, 10_000, "f1", "a1"), shot("s2", 10_000, 12_794, "f1", "a2"));
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots)));
        String message = error.getMessage();
        assertTrue(message.contains("12794"), message);
        assertTrue(message.contains("60000"), message);
        assertTrue(message.contains("47206"), message);
        assertTrue(message.contains("s2"), message);
        assertTrue(message.contains("不足"), message);
    }

    @Test
    void emptyStoryboardIsABusinessErrorNotACrash() {
        // 空镜头表由 index() 更早拦下、抓不到末镜；锁定它仍是可重试的业务异常，而不是 NoSuchElementException。
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, List.of())));
        assertTrue(error.getMessage().contains("Storyboard.shots"), error.getMessage());
    }

    @Test
    void overrunMessageIsWorded() {
        // endMs > duration 已经被“镜头时间轴断裂或越界”抓住，这里锁定它仍然指明哪一镜越界。
        var shots = List.of(shot("s1", 0, 10_000, "f1", "a1"), shot("s2", 10_000, 60_500, "f1", "a2"));
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots)));
        assertTrue(error.getMessage().contains("s2"), error.getMessage());
    }

    @Test
    void acceptsDeclaredVisualMethodAndKeepsOldPlansWithoutOneValid() {
        // 旧冻结产物没有 visualMethod（helper 默认 null），仍然通过；新分镜声明六种画法之一也通过。
        validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE,
            List.of(shot("s1", 0, 22_000, "f1", "a1"), withVisualMethod(shot("s2", 22_000, 60_000, "f1", null), "当场做一遍"))));
    }

    @Test
    void refusesVisualMethodOutsideTheSixDrawingModes() {
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE,
                List.of(shot("s1", 0, 22_000, "f1", "a1"), withVisualMethod(shot("s2", 22_000, 60_000, "f1", null), "配图")))));
        assertTrue(error.getMessage().contains("visualMethod"), error.getMessage());
    }

    @Test
    void refusesStoryBeatWithoutAnyEvidenceAnchor() {
        // 整片有事实引用还不够：被引用的叙事拍至少要有一镜落成事实。
        // 两镜都引用 b1、都没有 evidenceRefs；5 参 shot() helper 的 storyBeatRefs 固定为 b1，不能用在这里。
        var shots = List.of(beatShot("s1", 0, 9_000, null, "b1"), beatShot("s2", 9_000, 60_000, null, "b1"));
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots)));
        assertTrue(error.getMessage().contains("b1"), error.getMessage());
        assertTrue(error.getMessage().contains("s1"), error.getMessage());
    }

    @Test
    void acceptsStoryBeatWhenOneReferencingShotCitesEvidence() {
        var shots = List.of(beatShot("s1", 0, 9_000, null, "b1"), beatShot("s2", 9_000, 60_000, "f1", "b1"));
        validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots));
    }

    @Test
    void refusesCaptionYearThatIsNotInFrozenKnowledge() {
        var shots = List.of(shot("s1", 0, 22_000, "f1", "a1", "2026 年收益重新投入"),
            shot("s2", 22_000, 60_000, "f1", null));
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots)));
        assertTrue(error.getMessage().contains("s1"), error.getMessage());
        assertTrue(error.getMessage().contains("2026"), error.getMessage());
    }

    @Test
    void acceptsCaptionYearPresentInFrozenKnowledge() {
        var knowledge = new KnowledgeBrief("复利", "何为复利？", "收益重新投入",
            List.of(new Fact("f1", "2026 年收益重新投入本金", List.of("e1"))),
            List.of(new Evidence("e1", "https://example.org/compound", "2026 年每期收益重新投入本金")), List.of());
        var shots = List.of(shot("s1", 0, 22_000, "f1", "a1", "2026 年收益重新投入"),
            shot("s2", 22_000, 60_000, "f1", null));
        validate(knowledge, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots));
    }

    @Test
    void acceptsBarGridThatLandsWorldChangesOnDownbeats() {
        var shots = List.of(inWorld("s1", 0, 9_000, "w1"), inWorld("s2", 9_000, 22_000, "w1"),
            inWorld("s3", 22_000, 40_000, "w2"), inWorld("s4", 40_000, 60_000, "w2"));
        validate(KNOWLEDGE, BRIEF, VISUAL, grid(4, List.of(10_000, 22_000)),
            new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots));
    }

    @Test
    void refusesWorldChangeThatMissesTheBarGrid() {
        var shots = List.of(inWorld("s1", 0, 9_000, "w1"), inWorld("s2", 9_000, 22_000, "w1"),
            inWorld("s3", 22_000, 40_000, "w2"), inWorld("s4", 40_000, 60_000, "w2"));
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, BRIEF, VISUAL, grid(4, List.of(9_000, 10_000)),
                new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots)));
        assertTrue(error.getMessage().contains("s3"), error.getMessage());
        assertTrue(error.getMessage().contains("小节线"), error.getMessage());
    }

    @Test
    void refusesMeterOutsideTwoThreeFour() {
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, BRIEF, VISUAL, grid(5, List.of(10_000)),
                new Storyboard(VideoSpec.VERTICAL_NO_VOICE, List.of(shot("s1", 0, 22_000, "f1", "a1"),
                    shot("s2", 22_000, 60_000, "f1", null)))));
        assertTrue(error.getMessage().contains("meter"), error.getMessage());
    }

    @Test
    void refusesBarGridThatIsNotStrictlyAscendingOrInsideTheFilm() {
        invalidMusic(grid(4, List.of(22_000, 10_000)));
        invalidMusic(grid(4, List.of(0, 10_000)));
        invalidMusic(grid(4, List.of(10_000, 60_000)));
    }

    @Test
    void legacyMusicMapWithoutGridFieldsReadsBackEmpty() {
        // 旧冻结产物没有 meter/barStartsMs：读回 meter=null、barStarts=[]，校验跳过小节规则。
        var musicNode = (tools.jackson.databind.node.ObjectNode) JSON.readTree(JSON.writeValueAsString(MUSIC));
        musicNode.remove("meter");
        musicNode.remove("barStartsMs");
        var music = JSON.treeToValue(musicNode, MusicMap.class);
        assertNull(music.meter());
        assertTrue(music.barStartsMs().isEmpty());
        validate(KNOWLEDGE, BRIEF, VISUAL, music, new Storyboard(VideoSpec.VERTICAL_NO_VOICE,
            List.of(shot("s1", 0, 22_000, "f1", "a1"), shot("s2", 22_000, 60_000, "f1", null))));
    }

    @Test
    void acceptsStoryGrammarFromTheWhitelistWithoutInventingOneForLegacyBriefs() {
        var legacy = JSON.readValue(JSON.writeValueAsString(BRIEF), CreativeBrief.class);
        assertNull(legacy.storyGrammarId());
        assertNull(legacy.outputProfileId());
        assertFalse(JSON.readTree(JSON.writeValueAsString(legacy)).has("storyGrammarId"));
        assertFalse(JSON.readTree(JSON.writeValueAsString(legacy)).has("outputProfileId"));
        validate(KNOWLEDGE, legacy, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE,
            List.of(shot("s1", 0, 22_000, "f1", "a1"), shot("s2", 22_000, 60_000, "f1", null))));
        var declared = new CreativeBrief("本金会长大吗？", "只看每期利率", "收益也会生利息", "先展示翻倍，再解释机制",
            "滚雪球", "拉远揭示", 60_000, List.of(new StoryBeat("b1", "解释累积", "惊讶")), null, "scale-journey",
            "vertical-60-90s");
        validate(KNOWLEDGE, declared, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE,
            List.of(shot("s1", 0, 22_000, "f1", "a1"), shot("s2", 22_000, 60_000, "f1", null))));
    }

    @Test
    void refusesStoryGrammarOutsideTheWhitelist() {
        var bad = new CreativeBrief("本金会长大吗？", "只看每期利率", "收益也会生利息", "先展示翻倍，再解释机制",
            "滚雪球", "拉远揭示", 60_000, List.of(new StoryBeat("b1", "解释累积", "惊讶")), null, "三幕剧", null);
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, bad, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE,
                List.of(shot("s1", 0, 22_000, "f1", "a1"), shot("s2", 22_000, 60_000, "f1", null)))));
        assertTrue(error.getMessage().contains("storyGrammarId"), error.getMessage());
    }

    @Test
    void refusesOutputProfileThatIsNotEnabled() {
        // 横屏已登记但未启用：导演选它直接拒，提示当前只有竖屏档可选。
        var landscape = new CreativeBrief("本金会长大吗？", "只看每期利率", "收益也会生利息", "先展示翻倍，再解释机制",
            "滚雪球", "拉远揭示", 60_000, List.of(new StoryBeat("b1", "解释累积", "惊讶")), null, "mystery", "landscape-16-9");
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, landscape, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE,
                List.of(shot("s1", 0, 22_000, "f1", "a1"), shot("s2", 22_000, 60_000, "f1", null)))));
        assertTrue(error.getMessage().contains("未启用"), error.getMessage());
        // 未登记的规格同样拒绝。
        var unknown = new CreativeBrief("本金会长大吗？", "只看每期利率", "收益也会生利息", "先展示翻倍，再解释机制",
            "滚雪球", "拉远揭示", 60_000, List.of(new StoryBeat("b1", "解释累积", "惊讶")), null, "mystery", "square-1-1");
        assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, unknown, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE,
                List.of(shot("s1", 0, 22_000, "f1", "a1"), shot("s2", 22_000, 60_000, "f1", null)))));
    }

    @Test
    void acceptsCueBoundToAnActionInTheSameShot() {
        // 音效与画面同一事件：cue 绑 eventRef=0，落点就是该动作时刻，不必手写毫秒。
        var shots = List.of(shotWithCue(new SoundCuePlan(null, "whoosh", 0, null)),
            shot("s2", 22_000, 60_000, "f1", null));
        validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots));
    }

    @Test
    void acceptsCueBoundToABeatAnchorInTheSameShot() {
        var shots = List.of(shotWithCue(new SoundCuePlan(null, "whoosh", null, "a1")),
            shot("s2", 22_000, 60_000, "f1", null));
        validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots));
    }

    @Test
    void refusesCuePointingAtANonExistentAction() {
        var shots = List.of(shotWithCue(new SoundCuePlan(null, "whoosh", 3, null)),
            shot("s2", 22_000, 60_000, "f1", null));
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots)));
        assertTrue(error.getMessage().contains("动作下标"), error.getMessage());
    }

    @Test
    void refusesHookPlanBelowTheAttentionThreshold() {
        // 五维都在范围内但总分 14：写稿阶段退回，不进入导演。
        var weak = new HookPlan("counterintuitive", "一块木块", "为什么每次都会翻倍", "一块变两块",
            new HookScore(3, 3, 2, 3, 3));
        var error = assertThrows(HeronBusinessException.class, () -> validateHookPlan(weak));
        assertTrue(error.getMessage().contains("钩子总分"), error.getMessage());
    }

    @Test
    void refusesHookTypeOutsideTheWhitelist() {
        var unknown = new HookPlan("big_reveal", "一块木块", "为什么", "一块变两块",
            new HookScore(4, 4, 4, 4, 4));
        var error = assertThrows(HeronBusinessException.class, () -> validateHookPlan(unknown));
        assertTrue(error.getMessage().contains("HookPlan"), error.getMessage());
    }

    @Test
    void refusesHookTextTooLongForThreeSeconds() {
        var plan = new HookPlan("counterintuitive", "一块木块", "为什么", "一".repeat(41),
            new HookScore(5, 5, 5, 5, 0));
        var error = assertThrows(HeronBusinessException.class, () -> validateHookPlan(plan));
        assertTrue(error.getMessage().contains("40 字"), error.getMessage());
    }

    @Test
    void acceptsHookPlanAtTheThreshold() {
        var ok = new HookPlan("counterintuitive", "一块木块在画面中央变成两块", "为什么每次都会翻倍",
            "一块变两块，再变四块？", new HookScore(4, 4, 3, 4, 3));
        validateHookPlan(ok);
    }

    @Test
    void refusesCuePointingAtABeatOutsideItsShot() {
        // a4 在 22s，s1 的时间窗是 [0, 22s)：落在边界上不算本镜内。
        var shots = List.of(shotWithCue(new SoundCuePlan(null, "whoosh", null, "a4")),
            shot("s2", 22_000, 60_000, "f1", null));
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots)));
        assertTrue(error.getMessage().contains("拍点"), error.getMessage());
    }

    private static ShotPlan shotWithCue(SoundCuePlan cue) {
        return new ShotPlan("s1", 0, 22_000, "理解累积", List.of("f1"), List.of("b1"), "收益也会生利息",
            "雪球在坡中间", List.of(new VisualAction(500, "雪球变大", "a1")), "拉远", "match cut",
            List.of(cue), List.of(), List.of(), "w1");
    }

    @Test
    void refusesCueWithoutAnyAnchor() {
        var shots = List.of(shotWithCue(new SoundCuePlan(null, "whoosh", null, null)),
            shot("s2", 22_000, 60_000, "f1", null));
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots)));
        assertTrue(error.getMessage().contains("落点"), error.getMessage());
    }

    @Test
    void refusesCaptionPercentageThatIsNotInFrozenKnowledge() {
        var shots = List.of(shot("s1", 0, 22_000, "f1", "a1", "收益能涨 47%"),
            shot("s2", 22_000, 60_000, "f1", null));
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots)));
        assertTrue(error.getMessage().contains("47%"), error.getMessage());
    }

    @Test
    void acceptsCaptionPercentagePresentInFrozenKnowledge() {
        var knowledge = new KnowledgeBrief("复利", "何为复利？", "收益重新投入",
            List.of(new Fact("f1", "十年后收益 47%", List.of("e1"))),
            List.of(new Evidence("e1", "https://example.org/compound", "十年后收益 47%")), List.of());
        var shots = List.of(shot("s1", 0, 22_000, "f1", "a1", "十年后收益 47%"),
            shot("s2", 22_000, 60_000, "f1", null));
        validate(knowledge, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots));
    }

    @Test
    void acceptsBareIntegerThatIsJustSequencing() {
        // 「三步」「第 2 镜」是编排语言，不是事实主张，不该被数值对账误伤。
        var shots = List.of(shot("s1", 0, 22_000, "f1", "a1", "三步看清复利"),
            shot("s2", 22_000, 60_000, "f1", null));
        validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots));
    }

    private static MusicMap grid(Integer meter, List<Integer> barStartsMs) {
        return new MusicMap("test-track", "local:test-track", "CC0-1.0", "preview+publish", 120, 60_000,
            List.of(new MusicSection("intro", 0, 10_000), new MusicSection("build", 10_000, 60_000)),
            List.of(new BeatAnchor("a1", 500, .8), new BeatAnchor("a3", 9_000, .7),
                new BeatAnchor("a2", 10_500, .9), new BeatAnchor("a4", 22_000, .6)),
            List.of(new EnergyPoint(0, .4)), meter, barStartsMs);
    }

    private static void invalidMusic(MusicMap music) {
        assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, BRIEF, VISUAL, music, new Storyboard(VideoSpec.VERTICAL_NO_VOICE,
                List.of(shot("s1", 0, 22_000, "f1", "a1"), shot("s2", 22_000, 60_000, "f1", null)))));
    }

    private static ShotPlan beatShot(String id, int start, int end, String fact, String beat) {
        return new ShotPlan(id, start, end, "理解累积", fact == null ? List.of() : List.of(fact), List.of(beat),
            "收益也会生利息", "雪球在坡中间", List.of(new VisualAction(start, "雪球变大", null)), "拉远", "match cut",
            List.of(), List.of(), List.of(), "w1");
    }

    private static ShotPlan withVisualMethod(ShotPlan shot, String method) {
        return new ShotPlan(shot.shotId(), shot.startMs(), shot.endMs(), shot.narrativePurpose(), shot.evidenceRefs(),
            shot.storyBeatRefs(), shot.caption(), shot.composition(), shot.actions(), shot.cameraMove(),
            shot.transitionOut(), shot.soundCues(), shot.recipeRefs(), shot.assetRefs(), shot.world(), shot.scene(),
            shot.motifRefs(), method);
    }

    private static void invalid(List<ShotPlan> shots) {
        assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots)));
    }

    private static ShotPlan motif(String id, int start, int end, String world, String motifRef) {
        return new ShotPlan(id, start, end, "理解累积", List.of("f1"), List.of("b1"), "收益也会生利息",
            "雪球在坡中间", List.of(new VisualAction(start, "雪球变大", null)), "拉远", "match cut",
            List.of(), List.of(), List.of(), world, null, motifRef == null ? List.of() : List.of(motifRef));
    }

    private static ShotPlan inWorld(String id, int start, int end, String world) {
        return new ShotPlan(id, start, end, "理解累积", List.of("f1"), List.of("b1"), "收益也会生利息",
            "雪球在坡中间", List.of(new VisualAction(start, "雪球变大", null)), "拉远", "match cut",
            List.of(), List.of(), List.of(), world);
    }

    @Test
    void refusesMajorChangeAfterAWaitBeatOnTheSameShot() {
        var mystery = new CreativeBrief("猜纸厚", "错觉", "揭示", "叙事", "母题", "结尾", 60_000,
            List.of(new StoryBeat("b1", "提问", "好奇")), null, "mystery", "vertical-60-90s");
        var actions = List.of(
            new VisualAction(500, "选项条弹出", "a1"),
            new VisualAction(3500, "等待选择", null),
            new VisualAction(3600, "纸层堆叠生长", null));
        var s1 = new ShotPlan("s1", 0, 22_000, "理解", List.of("f1"), List.of("b1"), "猜几次能到月亮",
            "纸横条居中", actions, "定", "cut", List.of(), List.of(), List.of(), "w1", null, List.of(), "停住");
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, mystery, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, List.of(s1,
                shot("s2", 22_000, 60_000, "f1", null)))));
        assertTrue(error.getMessage().contains("等待选择"), error.getMessage());
    }

    @Test
    void allowsReplayMontageAfterAWaitBeat() {
        // 重跑 14：停住之后接「反向扫过、重放累积过程」是蒙太奇复述，不是新的知识变化，不该判成主变化。
        var mystery = new CreativeBrief("猜纸厚", "错觉", "揭示", "叙事", "母题", "结尾", 60_000,
            List.of(new StoryBeat("b1", "提问", "好奇")), null, "mystery", "vertical-60-90s");
        var actions = List.of(
            new VisualAction(500, "薄片沿中线对折", "a1"),
            new VisualAction(1500, "薄片对折后半边停住", null),
            new VisualAction(2000, "右侧翻倍台阶从底层到顶层做一次快速反向扫过，重放四十二次累积过程", null));
        var s1 = new ShotPlan("s1", 0, 22_000, "理解", List.of("f1"), List.of("b1"), "猜几次",
            "薄片居中", actions, "定", "cut", List.of(), List.of(), List.of(), "w1");
        validate(KNOWLEDGE, mystery, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, List.of(s1,
            shot("s2", 22_000, 60_000, "f1", null))));
    }

    @Test
    void limitsMysteryOpeningShotToThreeActions() {
        var mystery = new CreativeBrief("猜纸厚", "错觉", "揭示", "叙事", "母题", "结尾", 60_000,
            List.of(new StoryBeat("b1", "提问", "好奇")), null, "mystery", "vertical-60-90s");
        var actions = List.of(
            new VisualAction(200, "入场", null),
            new VisualAction(800, "提问", null),
            new VisualAction(1600, "选项", null),
            new VisualAction(2800, "悬置", null));
        var s1 = new ShotPlan("s1", 0, 22_000, "理解", List.of("f1"), List.of("b1"), "猜几次",
            "纸横条", actions, "定", "cut", List.of(), List.of(), List.of(), "w1");
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, mystery, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, List.of(s1,
                shot("s2", 22_000, 60_000, "f1", null)))));
        assertTrue(error.getMessage().contains("超过 3"), error.getMessage());
    }

    @Test
    void refusesSideBySideWithoutComparableSubjects() {
        // 并排比却只写单一主体：真跑里画面变成同一纸叠重复三格，审片必然判「缺左右对照」。
        var s2 = withVisualMethod(shot("s2", 22_000, 60_000, "f1", null), "并排比");
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE,
                List.of(shot("s1", 0, 22_000, "f1", "a1"), s2))));
        assertTrue(error.getMessage().contains("并排比"), error.getMessage());
    }

    @Test
    void acceptsSideBySideWithTwoComparableSubjects() {
        var left = new ShotPlan("s1", 0, 22_000, "理解", List.of("f1"), List.of("b1"), "两种方案并排比较",
            "左半厚纸叠、右半薄纸片，并排对照", List.of(new VisualAction(500, "右侧纸叠变厚", "a1")),
            "定", "cut", List.of(), List.of(), List.of(), "w1", null, List.of(), "并排比");
        var right = shot("s2", 22_000, 60_000, "f1", null);
        validate(KNOWLEDGE, BRIEF, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE, List.of(left, right)));
    }

    @Test
    void resolveEventTimeAlignsCueWithSecondAction() {
        var actions = List.of(new VisualAction(500, "a0", null), new VisualAction(3200, "a1", null));
        int time = resolveEventTime(actions, Map.of(), 0, 22_000, 1, null, null);
        assertEquals(3200, time);
    }

    @Test
    void refusesDisplayClaimNumberWithoutFactRefs() {
        var shots = List.of(shot("s1", 0, 22_000, "f1", "a1", "十年后收益 47%"),
            shot("s2", 22_000, 60_000, "f1", null));
        var claims = List.of(new DisplayClaim("c1", "s1", DisplayClaim.KIND_CAPTION_NUMBER, "47%", List.of(), List.of()));
        var board = new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots, claims);
        var error = assertThrows(HeronBusinessException.class, () -> validateDisplayClaims(KNOWLEDGE, board, Path.of(".").toAbsolutePath()));
        assertTrue(error.getMessage().contains("factRefs"), error.getMessage());
    }

    @Test
    void refusesDisplayClaimNumberWithWrongUnit() {
        var knowledge = new KnowledgeBrief("复利", "何为复利？", "收益重新投入",
            List.of(new Fact("f1", "十年后收益 47%", List.of("e1"))),
            List.of(new Evidence("e1", "https://example.org/compound", "47%")), List.of());
        var shots = List.of(shot("s1", 0, 22_000, "f1", "a1", "收益 470‰"),
            shot("s2", 22_000, 60_000, "f1", null));
        var claims = List.of(new DisplayClaim("c1", "s1", DisplayClaim.KIND_CAPTION_NUMBER, "470‰",
            List.of("f1"), List.of()));
        var board = new Storyboard(VideoSpec.VERTICAL_NO_VOICE, shots, claims);
        var error = assertThrows(HeronBusinessException.class, () -> validateDisplayClaims(knowledge, board, Path.of(".").toAbsolutePath()));
        assertTrue(error.getMessage().contains("不一致"), error.getMessage());
    }

    @Test
    void acceptsRecipeReadoutWhenNumberCounterAndFactBound() {
        java.nio.file.Path root = java.nio.file.Path.of("data/creative-knowledge").toAbsolutePath().normalize();
        org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.isRegularFile(root.resolve("recipes/number-counter/recipe.json")));
        var knowledge = new KnowledgeBrief("复利", "何为复利？", "收益重新投入",
            List.of(new Fact("f1", "终值 47%", List.of("e1"))),
            List.of(new Evidence("e1", "https://example.org", "47%")), List.of());
        var actions = List.of(new VisualAction(500, "滚动", null));
        var s1 = new ShotPlan("s1", 0, 22_000, "理解", List.of("f1"), List.of("b1"), "终值 47%",
            "读数居中", actions, "定", "cut",
            List.of(), List.of("recipes/number-counter"), List.of(), "w1");
        var claims = List.of(new DisplayClaim("r1", "s1", DisplayClaim.KIND_RECIPE_READOUT, "47%",
            List.of("f1"), List.of()));
        var board = new Storyboard(VideoSpec.VERTICAL_NO_VOICE, List.of(s1, shot("s2", 22_000, 60_000, "f1", null)), claims);
        validateDisplayClaims(knowledge, board, root);
    }

    @Test
    void mergesShortShotsIntoTheirNeighbour() {
        // 真跑里 s16 只有 441ms，任何字幕都装不下；合并进邻居比逼模型全量重排 15 镜便宜得多。
        var s1 = shot("s1", 0, 9_000, "f1", "a1");
        var tiny = shot("s16", 9_000, 9_441, "f1", null);
        var s2 = shot("s2", 9_441, 60_000, "f1", null);
        var merged = mergeShortShots(List.of(s1, tiny, s2));
        assertEquals(2, merged.size());
        assertEquals(9_441, merged.get(0).endMs(), "过短镜并入前镜：endMs 延到后镜起点");
        assertEquals(9_441, merged.get(1).startMs());
        assertEquals(60_000, merged.get(1).endMs());
        // 首镜过短时并入后一镜：startMs 提前到 0，保持时间轴从 0 开始。
        var tinyFirst = mergeShortShots(List.of(shot("s0", 0, 500, "f1", null), shot("s1", 500, 60_000, "f1", "a1")));
        assertEquals(1, tinyFirst.size());
        assertEquals(0, tinyFirst.getFirst().startMs());
    }

    @Test
    void rechainsTimelineWhenDisjointShortShotIsDropped() {
        var s1 = shot("s1", 0, 9_000, "f1", "a1");
        var floating = shot("sx", 10_000, 10_400, "f1", null);
        var s2 = shot("s2", 17_020, 60_000, "f1", null);
        var merged = mergeShortShots(List.of(s1, floating, s2));
        assertEquals(2, merged.size());
        assertEquals(17_020, merged.get(0).endMs(), "间隙并进前镜：s1 延伸到 s2 起点");
        assertEquals(17_020, merged.get(1).startMs(), "后续镜头保持原时间");
        assertEquals(60_000, merged.get(1).endMs(), "末镜 endMs 不变，仍对齐全片时长");
    }

    @Test
    void allowsCompositionLayoutLeaveSpaceClause() {
        var mystery = new CreativeBrief("猜纸厚", "错觉", "揭示", "叙事", "母题", "结尾", 60_000,
            List.of(new StoryBeat("b1", "提问", "好奇")), null, "mystery", "vertical-60-90s");
        var layout = new ShotPlan("s3", 22_000, 60_000, "理解", List.of("f1"), List.of("b1"), "对折",
            "米白桌面上单层折纸层块贴下缘，右侧留出对折后加厚的落位空间",
            List.of(new VisualAction(23_000, "薄纸对折成两层", null)), "推", "cut",
            List.of(), List.of(), List.of(), "w1");
        validate(KNOWLEDGE, mystery, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE,
            List.of(shot("s1", 0, 22_000, "f1", "a1"), layout)));
    }

    @Test
    void readableCaptionNeverExceedsTheReadingBudget() {
        // 重跑 13：19 字字幕在 3762ms 镜头里差 5ms；末尾标点恰好落在预算位时旧实现把整句原样返回。
        String caption = "一张纸，对折四十几次，真能碰到月亮吗？";
        int duration = 3_762;
        int budget = (duration - 600) * 6 / 1_000;
        String fitted = readableCaption(caption, duration);
        assertTrue(fitted.length() <= budget, "截短后字数必须装得下：" + fitted.length() + " > " + budget);
        assertEquals("一张纸，对折四十几次，", fitted);
    }

    @Test
    void stripsCompositionClauseThatActionsDoNotDeliver() {
        // 重跑 12：composition 写了 actions 没兑现的动作分句。sanitize 直接删该分句，不让整片退回重排。
        var actions = List.of(new VisualAction(23_000, "台阶升高一档", null));
        String stripped = stripUncoveredMotion("米白纸面，刻度环亮点加速前进", actions);
        assertEquals("米白纸面", stripped);
        assertEquals("刻度环亮点加速前进", stripUncoveredMotion("刻度环亮点加速前进", actions),
            "全被删时保留原文");
        assertEquals("米白纸面，台阶升高一档", stripUncoveredMotion("米白纸面，台阶升高一档", actions),
            "全部兑现时原样返回");
        // 剥离后的构图要通过 coverage 契约。
        var mystery = new CreativeBrief("猜纸厚", "错觉", "揭示", "叙事", "母题", "结尾", 60_000,
            List.of(new StoryBeat("b1", "提问", "好奇")), null, "mystery", "vertical-60-90s");
        var cleaned = new ShotPlan("s2", 22_000, 60_000, "理解", List.of("f1"), List.of("b1"), "标题写猜想",
            stripped, actions, "推", "cut", List.of(), List.of(), List.of(), "w1");
        validate(KNOWLEDGE, mystery, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE,
            List.of(shot("s1", 0, 22_000, "f1", "a1"), cleaned)));
    }

    @Test
    void allowsCompositionNegationBeforeMotionVerb() {
        // 重跑 9：composition「纸柱尚未堆叠」是否定式静态描述，不是动作承诺，不应被 coverage 契约打回。
        var mystery = new CreativeBrief("猜纸厚", "错觉", "揭示", "叙事", "母题", "结尾", 60_000,
            List.of(new StoryBeat("b1", "提问", "好奇")), null, "mystery", "vertical-60-90s");
        var negated = new ShotPlan("s2", 22_000, 60_000, "理解", List.of("f1"), List.of("b1"), "标题写猜想",
            "米白纸面，纸柱尚未堆叠，读数带停住不再增长，刻度停止生长，仅一页平铺",
            List.of(new VisualAction(23_000, "标题浮现", null)),
            "推", "cut", List.of(), List.of(), List.of(), "w1");
        validate(KNOWLEDGE, mystery, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE,
            List.of(shot("s1", 0, 22_000, "f1", "a1"), negated)));
    }

    @Test
    void refusesCompositionMotionThatActionsDoNotDeliver() {
        // s3 真跑缺口：composition 承诺「刻度环亮点加速前进」，actions 只有台阶升高，审片要求画计划里没有的动作。
        var mystery = new CreativeBrief("猜纸厚", "错觉", "揭示", "叙事", "母题", "结尾", 60_000,
            List.of(new StoryBeat("b1", "提问", "好奇")), null, "mystery", "vertical-60-90s");
        var uncovered = new ShotPlan("s3", 22_000, 60_000, "理解", List.of("f1"), List.of("b1"), "标尺单位换成厘米",
            "米白纸面，刻度环亮点加速前进", List.of(new VisualAction(23_000, "台阶升高一档", null)),
            "推", "cut", List.of(), List.of(), List.of(), "w1");
        var error = assertThrows(HeronBusinessException.class,
            () -> validate(KNOWLEDGE, mystery, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE,
                List.of(shot("s1", 0, 22_000, "f1", "a1"), uncovered))));
        assertTrue(error.getMessage().contains("刻度环亮点"), error.getMessage());
        // 把动作写进 actions 后通过。
        var covered = new ShotPlan("s3", 22_000, 60_000, "理解", List.of("f1"), List.of("b1"), "标尺单位换成厘米",
            "米白纸面，刻度环亮点加速前进", List.of(new VisualAction(23_000, "刻度环亮点沿环前进", null),
                new VisualAction(30_000, "台阶升高一档", null)), "推", "cut", List.of(), List.of(), List.of(), "w1");
        validate(KNOWLEDGE, mystery, VISUAL, MUSIC, new Storyboard(VideoSpec.VERTICAL_NO_VOICE,
            List.of(shot("s1", 0, 22_000, "f1", "a1"), covered)));
    }

    @Test
    void skipsOpeningEvidenceBoundaryShot() {
        // 真跑 math 首条：s4 从 11600ms 开始，开场窗口只剩 400ms，动作在 12794ms 必然落在开场后。
        // 边界镜交给开场后审片，不再被开场动作证据闸判死。
        var boundary = new ShotPlan("s4", 11_600, 17_020, "揭示", List.of("f1"), List.of("b1"), "纸柱与书齐平",
            "暖灰桌面，纸柱与书并排", List.of(new VisualAction(12_794, "纸柱阶梯顶缘与书脊剪影上缘齐平", null)),
            "固定", "cut", List.of(), List.of(), List.of(), "w1");
        var storyboard = new Storyboard(VideoSpec.VERTICAL_NO_VOICE,
            List.of(shot("s1", 0, 4_000, "f1", "a1"), shot("s2", 4_000, 8_000, "f1", null),
                shot("s3", 8_000, 11_600, "f1", null), boundary, shot("s5", 17_020, 60_000, "f1", null)));
        assertDoesNotThrow(() -> validateOpeningActions(storyboard));
    }

    private static ShotPlan shot(String id, int start, int end, String fact, String beat) {
        return shot(id, start, end, fact, beat, "收益也会生利息");
    }

    private static ShotPlan shot(String id, int start, int end, String fact, String beat, String caption) {
        int actionAt = beat == null ? start : beat.equals("a1") ? 500 : 10_500;
        return new ShotPlan(id, start, end, "理解累积", List.of(fact), List.of("b1"), caption,
            "雪球在坡中间", List.of(new VisualAction(actionAt, "雪球变大", beat)), "拉远", "match cut",
            List.of(), List.of(), List.of(), "w1");
    }
}
