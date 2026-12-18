package org.dromara.heron.article.pipeline;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.dromara.heron.article.quality.ArticleFormatProfile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 审核前确定性预检查回归：复述段（含跨卡重述结论）、长句、模板过渡与跨段 16 字重复必须被指出，
 * 配图候选缺失等硬项必须在模型审核前阻断。
 */
@DisplayName("图文确定性预检查：复述/长句/模板腔与硬门")
class ArticlePrecheckRegressionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SOURCE = "6.3 Astra 272K Token 16 美元 60 美元，持续模式通过数千次模拟解决关卡难度问题。";
    private static final ArticleFormatProfile FORMAT = ArticleFormatProfile.resolve("standard");

    private static ObjectNode plan(int cards, int bodyTarget) {
        ObjectNode plan = JSON.createObjectNode().put("body_target", bodyTarget);
        var array = plan.putArray("evidence_cards");
        for (int i = 0; i < cards; i++) array.addObject().put("quote", "引文" + i);
        return plan;
    }

    private static ObjectNode draft(int[] cards, String... texts) {
        ObjectNode draft = JSON.createObjectNode().put("title", "GPT-6.3 Astra 发布：审美与额度变化全解读");
        var array = draft.putArray("paragraphs");
        for (int i = 0; i < texts.length; i++) {
            array.addObject().put("card", cards[i]).put("text", texts[i]);
        }
        return draft;
    }

    private static boolean has(ArticlePrecheck.Report report, String code, String locationPart) {
        return report.findings().stream().anyMatch(f -> code.equals(f.code()) && f.location().contains(locationPart));
    }

    @Test
    @DisplayName("第 3 段复述第 2 段（同卡无新增数字）必须被识别为重复段")
    void sameCardRestatementIsFlagged() {
        String p2 = "单次请求的输入量超过 272K Token 后，16 美元和 60 美元的单价覆盖整个请求，不只是超出的那一段。";
        String p3 = "一旦单次请求的输入量越过 272K Token，16 美元和 60 美元的新单价就覆盖整个请求，而不只是超出的那一段。";
        var report = ArticlePrecheck.inspect(draft(new int[]{2, 2}, p2, p3), plan(5, 0), SOURCE, FORMAT, null);

        assertTrue(has(report, "duplicate_paragraph", "paragraphs:1,2"),
            "应指出第 2、3 段复述：" + report.summary());
        assertFalse(report.findings().stream().anyMatch(f -> "duplicate_paragraph".equals(f.code()) && f.hard()),
            "复述段是软项，应交给最小修订而非直接判死");
    }

    @Test
    @DisplayName("跨卡复述结论（第 12 段重述第 10/11 段）也必须被识别")
    void crossCardRestatementIsFlagged() {
        String p1 = "单次请求的输入量超过 272K Token 后，16 美元和 60 美元的单价覆盖整个请求，不只是超出的那一段。";
        String p2 = "持续模式通过反复调整渲染参数与数千次模拟，解决关卡难度突然升高的问题。";
        String p3 = "持续模式通过反复调整渲染与模拟，解决关卡难度突然升高的问题。";
        var report = ArticlePrecheck.inspect(draft(new int[]{2, 6, 7}, p1, p2, p3), plan(8, 0), SOURCE, FORMAT, null);

        assertTrue(has(report, "duplicate_cross_card", "paragraphs:2,3"),
            "应指出跨卡复述结论：" + report.summary());
    }

    @Test
    @DisplayName("长句、模板过渡与跨段 16 字重复写入预检查提示")
    void longSentenceBoilerplateAndRepeatedPhraseAreFlagged() {
        String longSentence = "在单次请求的输入量超过二百七十二K Token之后，平台会把十六美元和六十美元的新单价覆盖到整个请求而不只是超出部分，而且这条规则同时影响输入与输出两侧的计费。";
        String boilerplate1 = "换句话说，持续模式反复调整渲染参数并做数千次模拟，解决关卡难度突然升高的问题。";
        String boilerplate2 = "换句话说，长文档可以直接交给模型做结构整理，输出结果仍需逐条核对。";
        String repeated1 = "这次更新把整次请求的计费口径写清楚了，用户需要先核对单次请求输入量。";
        String repeated2 = "这次更新把整次请求的计费口径写清楚了，开发者应按任务分配额度。";
        var report = ArticlePrecheck.inspect(
            draft(new int[]{1, 2, 3, 4, 5}, longSentence, boilerplate1, boilerplate2, repeated1, repeated2),
            plan(6, 0), SOURCE, FORMAT, null);

        assertTrue(report.findings().stream().anyMatch(f -> "sentence_length".equals(f.code())),
            "应指出长句：" + report.summary());
        assertTrue(report.findings().stream().anyMatch(f -> "boilerplate".equals(f.code())),
            "应指出模板化过渡：" + report.summary());
        assertTrue(report.findings().stream().anyMatch(f -> "repeated_phrase".equals(f.code())),
            "应指出跨段 16 字重复：" + report.summary());
    }

    @Test
    @DisplayName("带配图意图但视觉阶段没有候选图是硬阻断")
    void missingImageOfferBlocksBeforeReview() {
        ObjectNode draft = draft(new int[]{1}, "单次请求的输入量超过 272K Token 后，16 美元和 60 美元的单价覆盖整个请求。");
        ((ObjectNode) draft.path("paragraphs").get(0)).put("image_query", "server room");
        var report = ArticlePrecheck.inspect(draft, plan(5, 0), SOURCE, FORMAT, Set.of());

        assertTrue(report.hardBlocked());
        assertTrue(has(report, "image_offer_missing", "paragraph:1"));
    }
}
