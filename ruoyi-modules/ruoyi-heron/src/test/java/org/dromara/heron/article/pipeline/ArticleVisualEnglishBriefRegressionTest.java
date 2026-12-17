package org.dromara.heron.article.pipeline;

import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.visual.VisualKind;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 回归：真实 run 在 visual.acquire 被「程序化视觉标题或标注含无绑定数字：24」拒收。
 * 根因是策划提示词要求 illustration_brief 用英文（{@code "24-hour"}），证据卡引文是中文
 * {@code "24 小时"}，NumericTokens 把前者抽成裸数字 24、后者抽成 24小时，严格比对误报。
 */
class ArticleVisualEnglishBriefRegressionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void englishUnitBriefNumberIsSupportedByChineseEvidence() {
        ObjectNode part = part("最多 24 小时，得分从 67.3% 提升至 78.5%。",
            "最长给 24 小时，得分从 67.3% 提升至 78.5%。",
            "当每道题最多给予 24 小时时，模型得分从 67.3% 提升至 78.5%。");

        assertDoesNotThrow(() -> ArticleVisualContract.buildSpec(part, VisualKind.CHART, "plain-sketch"));
    }

    @Test
    void chineseTitleAndOnlyChineseLabelsAvoidProcessOverflow() {
        // 回归：真实 run 第 9 段 process 用英文 anchor 当标题、并把第 4 个英文 element 当第 4 个步骤标注，
        // 实测画布溢出（标题 1805px > 1780px，英文标注越出卡片 1.5px）；改回中文标题与中文 labels 后无溢出。
        ObjectNode part = (ObjectNode) JSON.readTree("""
            {
              "text": "声音和视频帧一起编码。",
              "card": 5,
              "image_query": "audio waveform video frames",
              "image_role": "concept",
              "visual_kind": "process",
              "visual_theme": "editorial-ink",
              "visual_format": "deep-explainer",
              "visual_ref": "claim:card-5",
              "visual_title": "声音与视频帧联合编码示意",
              "visual_evidence": {
                "claim": "声音作为 Token 处理，连续视频帧联合编码。",
                "quote": "声音作为 Token 处理，连续视频帧联合编码。"
              },
              "illustration_brief": {
                "anchor": "Audio waveform and video frames converging into shared token blocks",
                "structure_type": "process",
                "metaphor": "Sound and motion encoded together rather than transcribed separately",
                "elements": ["audio waveform", "consecutive video frames", "shared token blocks", "joint encoding arrow"],
                "labels": ["声音", "视频帧", "联合编码"],
                "seed": 43
              }
            }
            """);

        var spec = ArticleVisualContract.buildSpec(part, VisualKind.PROCESS, "editorial-ink");

        assertEquals("声音与视频帧联合编码示意", spec.title());
        assertEquals(List.of("声音", "视频帧", "联合编码"),
            spec.data().stream().map(item -> item.label()).toList());
    }

    @Test
    void englishElementNumbersOutsideEvidenceDoNotFailWhenLabelsPresent() {
        // 回归：真实 run 第 5 段 comparison 的英文 elements 写「a 80 versus 20 preference bar」，
        // 80% 在证据里而 20 是画面构图描述；elements 不参与展示时不能再被数字闸扫成无绑定数字。
        ObjectNode part = (ObjectNode) JSON.readTree("""
            {
              "text": "在近 80% 的对比中评审更偏好新模型。",
              "card": 3,
              "image_query": "website design comparison UI",
              "image_role": "concept",
              "visual_kind": "comparison",
              "visual_theme": "isometric-diagram",
              "visual_format": "deep-explainer",
              "visual_ref": "claim:card-3",
              "visual_title": "网站生成结果的并排对比示意",
              "visual_evidence": {
                "claim": "855 条网站提示词对比中，近 80% 评审更偏好新模型。",
                "quote": "针对 855 条网站生成提示词对比测试，在近 80% 的对比中评审者更喜欢新模型。"
              },
              "illustration_brief": {
                "anchor": "two abstract browser windows side by side on a clean white canvas",
                "structure_type": "comparison",
                "metaphor": "nearly four out of five comparisons favor the new model",
                "elements": ["two abstract website frames", "a 80 versus 20 preference bar"],
                "labels": ["855条", "近80%", "网站对比"],
                "seed": 31
              }
            }
            """);

        assertDoesNotThrow(() -> ArticleVisualContract.buildSpec(part, VisualKind.COMPARISON, "plain-sketch"));
    }

    @Test
    void processStepsUseLabelsInsteadOfNarrativeNumbers() {
        // 回归：真实 run 第 2 段 process 正文含 272K/16/60，旧逻辑把这三个数字又追加成 3 个步骤（共 7 步），
        // 纵向行高不足导致画布溢出；步骤只应来自中文 labels。
        ObjectNode part = (ObjectNode) JSON.readTree("""
            {
              "text": "单次请求的输入超过 272K Token 时，输入和输出价格分别上涨至 16 美元和 60 美元，且适用于整个请求。",
              "card": 2,
              "image_query": "token pricing threshold request envelope",
              "image_role": "concept",
              "visual_kind": "process",
              "visual_theme": "flat-editorial",
              "visual_format": "deep-explainer",
              "visual_ref": "claim:card-2",
              "visual_title": "单次输入超过 272K Token 后整段请求按高价计费",
              "visual_evidence": {
                "claim": "单次请求输入超 272K Token 时，整段请求改按更高单价计费。",
                "quote": "当单次请求的输入超过 272K Token 时，输入和输出价格分别上涨至 16 美元和 60 美元，且适用于整个请求。"
              },
              "illustration_brief": {
                "anchor": "a single API request envelope passing a token threshold gate",
                "structure_type": "threshold pricing flow",
                "metaphor": "one oversized request crosses a gate and the whole package switches to a higher price tag",
                "elements": ["request envelope", "token counter", "threshold gate"],
                "labels": ["272K门槛", "输入16", "输出60", "整段计费"],
                "seed": 21
              }
            }
            """);

        var spec = ArticleVisualContract.buildSpec(part, VisualKind.PROCESS, "flat-editorial");

        assertEquals(List.of("272K门槛", "输入16", "输出60", "整段计费"),
            spec.data().stream().map(item -> item.label()).toList());
    }

    @Test
    void positiveSignLabelIsSupportedButNegativeSignStillRejected() {
        // 回归：真实 run 标签写「速度+25%」，证据写「提升了 25%」；正号只是强调方向，负号仍必须严格匹配。
        ObjectNode plus = (ObjectNode) JSON.readTree("""
            {
              "text": "额度提高至 3 倍，速度提升 25%。",
              "card": 4,
              "image_query": "subscription quota speed comparison",
              "image_role": "concept",
              "visual_kind": "comparison",
              "visual_theme": "editorial-ink",
              "visual_format": "deep-explainer",
              "visual_ref": "claim:card-4",
              "visual_title": "使用额度提升 3 倍与速度提升 25% 的对比示意",
              "visual_evidence": {
                "claim": "额度 3 倍，速度升 25%。",
                "quote": "模型使用额度提高至上一代的 3 倍，服务速度均提升了 25%。"
              },
              "illustration_brief": {
                "anchor": "Two gauge dials showing 3x quota and 25% speed",
                "structure_type": "before-after comparison",
                "metaphor": "More quota and faster service as twin dials turning upward",
                "elements": ["quota gauge", "speed dial"],
                "labels": ["额度3倍", "速度+25%"],
                "seed": 43
              }
            }
            """);
        assertDoesNotThrow(() -> ArticleVisualContract.buildSpec(plus, VisualKind.COMPARISON, "plain-sketch"));

        ((ObjectNode) plus.path("illustration_brief")).putArray("labels").add("额度3倍").add("速度-25%");
        var error = assertThrows(HeronBusinessException.class,
            () -> ArticleVisualContract.buildSpec(plus, VisualKind.COMPARISON, "plain-sketch"));
        assertEquals("visual_gate_failed", error.getCode());
        assertTrue(error.getMessage().contains("-25%"), error.getMessage());
    }

    @Test
    void numberAbsentFromEvidenceIsStillRejected() {
        ObjectNode part = part("得分从 67.3% 提升至 78.5%。",
            "模型得分从 67.3% 提升至 78.5%。",
            "模型得分从 67.3% 提升至 78.5%。");

        var error = assertThrows(HeronBusinessException.class,
            () -> ArticleVisualContract.buildSpec(part, VisualKind.CHART, "plain-sketch"));
        assertEquals("visual_gate_failed", error.getCode());
        assertTrue(error.getMessage().contains("24"), error.getMessage());
    }

    private static ObjectNode part(String text, String claim, String quote) {
        ObjectNode part = (ObjectNode) JSON.readTree("""
            {
              "card": 7,
              "image_query": "math research score comparison",
              "image_role": "concept",
              "visual_kind": "chart",
              "visual_theme": "plain-sketch",
              "visual_format": "deep-explainer",
              "visual_ref": "claim:card-7",
              "visual_title": "24小时持续模式前后得分对比",
              "visual_evidence": {
                "claim": "%s",
                "quote": "%s"
              },
              "illustration_brief": {
                "anchor": "24-hour mathematical research evaluation",
                "structure_type": "before-after bar chart",
                "metaphor": "score rises from 67.3%% to 78.5%% with up to 24 hours",
                "elements": ["Max reasoning baseline", "24-hour persistent mode", "score bars"],
                "labels": ["67.3%%", "78.5%%"],
                "seed": 46,
                "style_card": "plain-sketch"
              }
            }
            """.formatted(claim, quote));
        part.put("text", text);
        return part;
    }
}
