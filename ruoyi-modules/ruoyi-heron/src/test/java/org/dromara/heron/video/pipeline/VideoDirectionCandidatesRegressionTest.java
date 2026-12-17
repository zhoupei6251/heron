package org.dromara.heron.video.pipeline;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.creative.*;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.support.OpenAiModelClient;
import org.dromara.heron.video.quality.QualityCriteria;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 导演视觉方向候选：不足/雷同拒收、静态自评择优、落选理由与视觉圣经冻结。 */
class VideoDirectionCandidatesRegressionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ProductionRunVo RUN = new ProductionRunVo(1, ProductionBizType.vibe_video, 2, 3, 1, "test", "{}");
    private static final KnowledgeBrief KNOWLEDGE = new KnowledgeBrief("指数增长", "何谓倍增？", "数量每轮翻倍",
        List.of(new Fact("f1", "数量每轮翻倍", List.of("e1"))),
        List.of(new Evidence("e1", "https://example.org", "数量每轮翻倍")), List.of());

    private static final String VISUAL_REPLY = """
        {"artDirection":"木工台微距","visualMotifs":["木块"],"palette":"#12161f / #f4efe6 / #e07a3f","typography":"本地黑体",
         "materials":"木纹","lighting":"侧光","camera":"俯拍","motion":"逐轮增量","layout":"保留底部字幕带",
         "continuityRules":"始终是同一台面",
         "worlds":[{"id":"w1","name":"木工台","palette":"#12161f / #f4efe6 / #e07a3f",
           "lighting":"左上侧光","material":"木纹","mood":"安静"}],
         "recipeRefs":[],
         "motifs":[{"id":"m1","name":"木块","drawing":"方木块，木纹","states":["一块","两块"]}]}
        """;

    @Test
    void rejectsTooFewDuplicateOrIncompleteCandidates() {
        var first = direction("d1", "剖面图鉴", "木块", "深蓝工坊", 4);
        var second = direction("d2", "纸艺微距", "折叠纸张", "米白纸面", 4);
        var third = direction("d3", "拼贴档案", "票据", "旧报纸", 4);
        var fourth = direction("d4", "水彩笔记", "墨滴", "浅绿纸面", 4);
        assertDirectionInvalid(null, "2–3");
        assertDirectionInvalid(List.of(first), "2–3");
        assertDirectionInvalid(List.of(first, second, third, fourth), "2–3");
        // 同流派、同母题、同色彩世界都算雷同：换名字的同一方向不是候选。
        assertDirectionInvalid(List.of(first, direction("d2", "剖面图鉴", "折叠纸张", "米白纸面", 4)), "雷同");
        assertDirectionInvalid(List.of(first, direction("d2", "纸艺微距", "木块", "米白纸面", 4)), "雷同");
        assertDirectionInvalid(List.of(first, direction("d2", "纸艺微距", "折叠纸张", "深蓝工坊", 4)), "雷同");
        // 16 项静态自评缺项、越界都拒。
        var missing = new VisualDirection("d2", "纸艺微距", "折叠纸张", "米白纸面", List.of(), "弧", "证据",
            Map.of("hook_3s", 4));
        assertDirectionInvalid(List.of(first, missing), "16 项");
        var badScores = new LinkedHashMap<>(second.scores());
        badScores.put("A1", 6);
        var outOfRange = new VisualDirection("d2", "纸艺微距", "折叠纸张", "米白纸面", List.of(), "弧", "证据", badScores);
        assertDirectionInvalid(List.of(first, outOfRange), "0–5");
        assertDoesNotThrow(() -> CreativeDirector.validateVisualDirections(List.of(first, second, third)));
    }

    @Test
    void selectsHighestSelfAssessmentAndExplainsRejectedCandidates() {
        var low = direction("d1", "剖面图鉴", "木块", "深蓝工坊", 3);
        var high = direction("d2", "纸艺微距", "折叠纸张", "米白纸面", 4);
        var choice = CreativeDirector.chooseVisualDirection(List.of(low, high));
        assertEquals("d2", choice.selected().id());
        assertEquals(1, choice.rejected().size());
        var rejected = choice.rejected().getFirst();
        assertEquals("d1", rejected.id());
        assertEquals("剖面图鉴", rejected.school());
        // 16 项 × 3 = 48 分落选，16 项 × 4 = 64 分胜出。
        assertTrue(rejected.reason().contains("48"), rejected.reason());
        assertTrue(rejected.reason().contains("64"), rejected.reason());

        // 同分取声明顺序靠前者，仍然有可读的落选理由。
        var tie = CreativeDirector.chooseVisualDirection(List.of(low, direction("d2", "纸艺微距", "折叠纸张", "米白纸面", 3)));
        assertEquals("d1", tie.selected().id());
        assertTrue(tie.rejected().getFirst().reason().contains("同分"), tie.rejected().getFirst().reason());
        // 旧冻结方案没有候选时不做择优。
        assertNull(CreativeDirector.chooseVisualDirection(List.of()));
    }

    @Test
    void briefRetriesOnceWithDirectionFeedbackThenRejectsNamed() {
        var low = direction("d1", "剖面图鉴", "木块", "深蓝工坊", 4);
        var high = direction("d2", "纸艺微距", "折叠纸张", "米白纸面", 4);
        var model = mock(OpenAiModelClient.class);
        when(model.modelName()).thenReturn("fixture-model");
        when(model.chat(eq(RUN), eq("creative-narrative"), anyString(), anyString()))
            .thenReturn(narrative("[]"), narrative(JSON.writeValueAsString(List.of(low, high))));
        var brief = new CreativeDirector(model).brief(RUN, KNOWLEDGE).creative().body();
        assertEquals(2, brief.visualDirections().size());
        var input = ArgumentCaptor.forClass(String.class);
        verify(model, times(2)).chat(eq(RUN), eq("creative-narrative"), anyString(), input.capture());
        assertTrue(input.getAllValues().get(1).contains("未过校验"));
        assertTrue(input.getAllValues().get(1).contains("visualDirections"));

        var stubborn = mock(OpenAiModelClient.class);
        when(stubborn.modelName()).thenReturn("fixture-model");
        when(stubborn.chat(eq(RUN), eq("creative-narrative"), anyString(), anyString()))
            .thenReturn(narrative("[]"));
        var failure = assertThrows(HeronBusinessException.class,
            () -> new CreativeDirector(stubborn).brief(RUN, KNOWLEDGE));
        assertEquals("creative_contract_invalid", failure.getCode());
        assertTrue(failure.getMessage().contains("visualDirections"), failure.getMessage());
        verify(stubborn, times(2)).chat(eq(RUN), eq("creative-narrative"), anyString(), anyString());
    }

    @Test
    void visualBibleFreezesSelectedDirectionAndRejectedReasons() {
        var low = direction("d1", "剖面图鉴", "会分裂的木块", "深蓝工坊", 3);
        var high = direction("d2", "纸艺微距", "折叠纸张", "米白纸面", 4);
        var model = mock(OpenAiModelClient.class);
        when(model.modelName()).thenReturn("fixture-model");
        when(model.chat(eq(RUN), eq("creative-narrative"), anyString(), anyString()))
            .thenReturn(narrative(JSON.writeValueAsString(List.of(low, high))));
        when(model.chat(eq(RUN), eq("creative-visual"), anyString(), anyString())).thenReturn(VISUAL_REPLY);
        var director = new CreativeDirector(model);
        var direction = director.brief(RUN, KNOWLEDGE);
        var artifact = director.visual(RUN, direction, List.of());

        var choice = artifact.body().directionChoice();
        assertNotNull(choice);
        assertEquals("d2", choice.selected().id());
        assertEquals("纸艺微距", choice.selected().school());
        assertEquals(1, choice.rejected().size());
        assertEquals("d1", choice.rejected().getFirst().id());
        assertTrue(choice.rejected().getFirst().reason().contains("低于选中方向"));

        var input = ArgumentCaptor.forClass(String.class);
        verify(model).chat(eq(RUN), eq("creative-visual"), anyString(), input.capture());
        var tree = JSON.readTree(input.getValue());
        assertEquals("d2", tree.path("visualDirection").path("id").asString());
        assertEquals("折叠纸张", tree.path("visualDirection").path("motif").asString());
        assertEquals("d1", tree.path("rejectedDirections").get(0).path("id").asString());
        assertTrue(tree.path("rejectedDirections").get(0).path("reason").asString().contains("48"));
        // 后续母题裁剪（forShots/withMotifs）不得把择优记录丢掉。
        assertEquals("d2", artifact.body().withMotifs(List.of()).directionChoice().selected().id());
        // 阶段状态经 JSON 落库再读回，择优结果与方向候选都还在。
        var reloaded = JSON.treeToValue(JSON.valueToTree(artifact.body()), VisualBible.class);
        assertEquals("d2", reloaded.directionChoice().selected().id());
        assertEquals("d1", reloaded.directionChoice().rejected().getFirst().id());
        var reloadedBrief = JSON.treeToValue(JSON.valueToTree(direction.creative().body()), CreativeBrief.class);
        assertEquals(2, reloadedBrief.visualDirections().size());
    }

    @Test
    void narrativeInputCarriesRecipeCardsOnlyWhenGiven() {
        var low = direction("d1", "剖面图鉴", "木块", "深蓝工坊", 4);
        var high = direction("d2", "纸艺微距", "折叠纸张", "米白纸面", 4);
        var model = mock(OpenAiModelClient.class);
        when(model.modelName()).thenReturn("fixture-model");
        when(model.chat(eq(RUN), eq("creative-narrative"), anyString(), anyString()))
            .thenReturn(narrative(JSON.writeValueAsString(List.of(low, high))));
        new CreativeDirector(model).brief(RUN, KNOWLEDGE, null, List.of(new RecipeCard("card/a", "纸艺摘要")));
        var input = ArgumentCaptor.forClass(String.class);
        verify(model).chat(eq(RUN), eq("creative-narrative"), anyString(), input.capture());
        var tree = JSON.readTree(input.getValue());
        assertEquals("card/a", tree.path("recipeCards").get(0).path("id").asString());
        assertTrue(tree.path("visualDirections").isMissingNode(), "候选在模型回复里，不在输入里");

        var legacy = mock(OpenAiModelClient.class);
        when(legacy.modelName()).thenReturn("fixture-model");
        when(legacy.chat(eq(RUN), eq("creative-narrative"), anyString(), anyString()))
            .thenReturn(narrative(JSON.writeValueAsString(List.of(low, high))));
        new CreativeDirector(legacy).brief(RUN, KNOWLEDGE);
        var legacyInput = ArgumentCaptor.forClass(String.class);
        verify(legacy).chat(eq(RUN), eq("creative-narrative"), anyString(), legacyInput.capture());
        assertTrue(JSON.readTree(legacyInput.getValue()).path("recipeCards").isMissingNode());
    }

    @Test
    void legacyBriefWithoutDirectionsKeepsVisualInputUnchanged() {
        var direction = new CreativeDirector.Direction(
            new Artifact<>("k", 1, "KnowledgeBrief", "h", "o", List.of(), KNOWLEDGE),
            new Artifact<>("c", 1, "CreativeBrief", "h", "o", List.of(),
                new CreativeBrief("h", "m", "r", "s", "v", "e", 60_000, List.of(), "", "mystery", "vertical-60-90s")));
        var model = mock(OpenAiModelClient.class);
        when(model.modelName()).thenReturn("fixture-model");
        when(model.chat(eq(RUN), eq("creative-visual"), anyString(), anyString())).thenReturn(VISUAL_REPLY);
        var artifact = new CreativeDirector(model).visual(RUN, direction, List.of());
        assertNull(artifact.body().directionChoice());
        var input = ArgumentCaptor.forClass(String.class);
        verify(model).chat(eq(RUN), eq("creative-visual"), anyString(), input.capture());
        var tree = JSON.readTree(input.getValue());
        assertTrue(tree.path("visualDirection").isMissingNode());
        assertTrue(tree.path("rejectedDirections").isMissingNode());
    }

    private static void assertDirectionInvalid(List<VisualDirection> directions, String fragment) {
        var failure = assertThrows(HeronBusinessException.class,
            () -> CreativeDirector.validateVisualDirections(directions));
        assertEquals("creative_contract_invalid", failure.getCode());
        assertTrue(failure.getMessage().contains(fragment), failure.getMessage());
    }

    private static VisualDirection direction(String id, String school, String motif, String world, int base) {
        return new VisualDirection(id, school, motif, world, List.of(), "体验弧 " + id, "对应 f1 的 " + id, scores(base));
    }

    private static Map<String, Integer> scores(int base) {
        var scores = new LinkedHashMap<String, Integer>();
        for (String id : QualityCriteria.IDS) {
            scores.put(id, base);
        }
        for (String id : List.of("A1", "A2", "A3", "A4", "A5", "A6")) {
            scores.put(id, base);
        }
        return scores;
    }

    private static String narrative(String directionsJson) {
        return """
            {"hook":"一块物件变成两块","revelation":"同一个规则重复产生指数增长","narrativeStrategy":"先猜再揭示",
             "visualMetaphor":"木块累积","endingIdea":"拉远显示整墙","durationMs":60000,
             "storyGrammarId":"mystery","outputProfileId":"vertical-60-90s",
             "hookPlan":{"type":"counterintuitive","firstFramePromise":"一块木块在空画面里分裂成两块",
              "curiosityGap":"为什么分裂会停不下来","hookText":"如果它每次都会变成两块？",
              "score":{"specificity":4,"address":4,"stakes":3,"curiosity":5,"brevity":4}},
             "storyBeats":[{"id":"b1","purpose":"看见翻倍","audienceEmotion":"惊讶"}],
             "visualDirections":%s}
            """.formatted(directionsJson);
    }
}
